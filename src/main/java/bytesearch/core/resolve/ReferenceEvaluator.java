package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.Via;
import bytesearch.core.resolve.Resolution.Failed;
import bytesearch.core.resolve.Resolution.Resolved;
import bytesearch.core.resolve.Resolution.Unknown;
import bytesearch.core.world.Trace;
import bytesearch.core.world.World;
import bytesearch.report.FindingCode;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Evaluates references in one world: resolution, then link checks. Thread-safe. */
public final class ReferenceEvaluator {

    private static final String OBJECT = "java/lang/Object";

    private final Resolver resolver;
    private final LinkChecker linkChecker;

    public ReferenceEvaluator(World world) {
        this.resolver = new Resolver(world);
        this.linkChecker = new LinkChecker(resolver);
    }

    /**
     * @param lambdaExtras for a {@link RefRole#LAMBDA_SAM} reference, the LAMBDA_MARKER/LAMBDA_BRIDGE references
     *                     that follow it; empty otherwise
     */
    public Outcome evaluate(Reference ref, List<Reference> lambdaExtras, ClassInfo accessor, Trace trace) {
        final Outcome raw = switch (ref.kind()) {
            case TYPE -> evaluateType(ref, accessor, trace);
            case FIELD_ACCESS -> evaluateMember(ref, accessor, trace);
            case METHOD_CALL -> ref.role() == RefRole.LAMBDA_SAM
                    ? evaluateLambda(ref, lambdaExtras, trace)
                    : evaluateMember(ref, accessor, trace);
            case METHOD_HANDLE -> evaluateMember(ref, accessor, trace);
            case STRING_CONSTANT, REFLECTION -> Outcome.OK;
        };
        return raw.ok() ? raw : decorate(raw, ref);
    }

    private Outcome evaluateType(Reference ref, ClassInfo accessor, Trace trace) {
        final Resolution resolution = resolver.resolveClass(ref.owner(), trace);
        if (resolution instanceof Resolved resolved) {
            final Outcome violation = linkChecker.checkType(ref, accessor, resolved);
            return violation != null ? violation : Outcome.resolved(resolved.declaringClass(), resolved.member());
        }
        return failure(resolution, ref);
    }

    private Outcome evaluateMember(Reference ref, ClassInfo accessor, Trace trace) {
        final Resolution resolution = resolveMember(ref, trace);
        if (resolution instanceof Resolved resolved) {
            final Outcome violation = linkChecker.checkMember(ref, accessor, resolved, trace);
            return violation != null ? violation : Outcome.resolved(resolved.declaringClass(), resolved.member());
        }
        return failure(resolution, ref);
    }

    private Resolution resolveMember(Reference ref, Trace trace) {
        if (LinkChecker.isFieldRef(ref)) {
            return resolver.resolveField(ref.owner(), ref.name(), ref.desc(), trace);
        }
        final boolean itf = ref.itf()
                || ref.kind() == ReferenceKind.METHOD_HANDLE && ref.opcode() == Opcodes.H_INVOKEINTERFACE
                || ref.kind() == ReferenceKind.METHOD_CALL && ref.opcode() == Opcodes.INVOKEINTERFACE;
        return itf
                ? resolver.resolveInterfaceMethod(ref.owner(), ref.name(), ref.desc(), trace)
                : resolver.resolveMethod(ref.owner(), ref.name(), ref.desc(), trace);
    }

    /**
     * The class LambdaMetafactory spins implements the functional interface (and markers) with one method named
     * like the call site, for the SAM descriptor and each bridge. Every abstract method the interfaces still
     * require must be one of those, or calling it throws AbstractMethodError.
     */
    private Outcome evaluateLambda(Reference sam, List<Reference> extras, Trace trace) {
        final Resolution resolution = resolver.resolveInterfaceMethod(sam.owner(), sam.name(), sam.desc(), trace);
        if (resolution instanceof Unknown || resolution instanceof Failed failed
                && failed.kind() == Resolution.FailureKind.MISSING_CLASS) {
            return failure(resolution, sam);
        }
        if (resolution instanceof Failed failed) {
            final String message = failed.kind() == Resolution.FailureKind.INTERFACE_EXPECTED
                    ? "Functional interface " + sam.owner() + " is no longer an interface"
                    : "Functional interface " + sam.owner() + " no longer has method " + sam.name() + " "
                    + sam.desc() + " that the lambda implements";
            return Outcome.broken(FindingCode.LAMBDA_INTERFACE_MISMATCH, RuntimeErrors.ABSTRACT_METHOD, message);
        }
        final Set<String> implemented = new LinkedHashSet<>();
        implemented.add(sam.desc());
        final List<String> interfaces = new ArrayList<>();
        interfaces.add(sam.owner());
        for (final Reference extra : extras) {
            if (extra.role() == RefRole.LAMBDA_BRIDGE) {
                implemented.add(extra.desc());
            } else if (extra.role() == RefRole.LAMBDA_MARKER) {
                interfaces.add(extra.owner());
            }
        }
        for (final String itf : interfaces) {
            final Resolution itfResolution = resolver.resolveClass(itf, trace);
            if (!(itfResolution instanceof Resolved resolvedItf) || resolvedItf.declaringClass() == null) {
                return failure(itfResolution, sam);
            }
            final Outcome uncovered = findUncoveredAbstractMethod(resolvedItf.declaringClass(), sam, implemented, trace);
            if (uncovered != null) {
                return uncovered;
            }
        }
        final Resolved samResolved = (Resolved) resolution;
        return Outcome.resolved(samResolved.declaringClass(), samResolved.member());
    }

    private Outcome findUncoveredAbstractMethod(ClassInfo itf, Reference sam, Set<String> implemented, Trace trace) {
        final Resolver.Superinterfaces supers = resolver.superinterfaces(itf, trace);
        if (supers.missing() != null) {
            return failure(resolver.lookup(supers.missing(), trace), sam);
        }
        final List<ClassInfo> hierarchy = new ArrayList<>();
        hierarchy.add(itf);
        hierarchy.addAll(supers.interfaces());
        final ClassInfo object = resolver.getWorld().find(OBJECT, trace);
        for (final ClassInfo declaring : hierarchy) {
            for (final MethodInfo method : declaring.getMethods()) {
                if (!method.isAbstract() || method.isStatic() || method.isPrivate()) {
                    continue;
                }
                if (method.name().equals(sam.name()) && implemented.contains(method.desc())) {
                    continue;
                }
                if (isPublicObjectMethod(object, method)) {
                    continue;
                }
                final Resolution selected = resolver.resolveInterfaceMethod(itf.getName(), method.name(),
                        method.desc(), trace);
                if (selected instanceof Resolved resolved && resolved.member() != null
                        && !resolved.member().isAbstract()) {
                    continue;
                }
                return Outcome.broken(FindingCode.LAMBDA_INTERFACE_MISMATCH, RuntimeErrors.ABSTRACT_METHOD,
                        "Functional interface " + itf.getName() + " now requires abstract method "
                                + method.display() + ", but the lambda implements " + sam.name() + " "
                                + String.join(", ", implemented));
            }
        }
        return null;
    }

    private static boolean isPublicObjectMethod(ClassInfo object, MethodInfo method) {
        if (object == null) {
            return false;
        }
        final MethodInfo objectMethod = object.findMethod(method.name(), method.desc());
        return objectMethod != null && objectMethod.isPublic() && !objectMethod.isStatic();
    }

    private static Outcome failure(Resolution resolution, Reference ref) {
        if (resolution instanceof Unknown unknown) {
            return new Outcome(Outcome.State.UNKNOWN, FindingCode.PLATFORM_UNKNOWN, null,
                    describe(ref) + " not found: the lookup reached " + unknown.missingClass()
                            + ", which isn't on the classpath or platform", null, null);
        }
        final Failed failed = (Failed) resolution;
        return switch (failed.kind()) {
            case MISSING_CLASS -> Outcome.broken(FindingCode.MISSING_CLASS, RuntimeErrors.NO_CLASS_DEF,
                    "Class " + failed.subject() + " not found"
                            + (failed.subject().equals(ref.owner()) ? "" : " (needed by " + describe(ref) + ")"));
            case MISSING_METHOD -> Outcome.broken(FindingCode.MISSING_METHOD, RuntimeErrors.NO_SUCH_METHOD,
                    describe(ref) + " not found");
            case MISSING_FIELD -> Outcome.broken(FindingCode.MISSING_FIELD, RuntimeErrors.NO_SUCH_FIELD,
                    describe(ref) + " not found");
            case CLASS_EXPECTED -> Outcome.broken(FindingCode.ITF_MISMATCH, RuntimeErrors.ICCE,
                    ref.owner() + " is an interface but " + describe(ref) + " is referenced as a class member");
            case INTERFACE_EXPECTED -> Outcome.broken(FindingCode.ITF_MISMATCH, RuntimeErrors.ICCE,
                    ref.owner() + " is a class but " + describe(ref) + " is referenced as an interface member");
        };
    }

    private static String describe(Reference ref) {
        if (ref.kind() == ReferenceKind.TYPE) {
            return "Class " + ref.owner();
        }
        if (LinkChecker.isFieldRef(ref)) {
            return "Field " + ref.targetDisplay();
        }
        return ("<init>".equals(ref.name()) ? "Constructor " : "Method ") + ref.targetDisplay();
    }

    /** Adds how the reference was reached, and wraps errors thrown while linking a call site (SPEC §A3.3.1). */
    private static Outcome decorate(Outcome outcome, Reference ref) {
        final String suffix;
        if (ref.lambdaSite()) {
            suffix = " (via lambda / method reference)";
        } else if (ref.via() == Via.INVOKEDYNAMIC) {
            suffix = " (via invokedynamic bootstrap)";
        } else if (ref.via() == Via.CONSTANT_DYNAMIC) {
            suffix = " (via ConstantDynamic bootstrap)";
        } else if (ref.via() == Via.LDC && ref.kind() == ReferenceKind.METHOD_HANDLE) {
            suffix = " (via method handle constant)";
        } else {
            suffix = "";
        }
        final boolean callSite = ref.via() == Via.INVOKEDYNAMIC || ref.via() == Via.CONSTANT_DYNAMIC;
        final String error = callSite && outcome.runtimeError() != null
                && outcome.code() != FindingCode.LAMBDA_INTERFACE_MISMATCH
                ? RuntimeErrors.BOOTSTRAP_METHOD + ": " + outcome.runtimeError()
                : outcome.runtimeError();
        return outcome.withRuntimeErrorAndMessage(error, outcome.message() + suffix);
    }

    public Resolver getResolver() {
        return resolver;
    }
}
