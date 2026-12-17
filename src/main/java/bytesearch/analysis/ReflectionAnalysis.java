package bytesearch.analysis;

import bytesearch.core.load.ReflectionApis;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.ReflectionFact;
import bytesearch.core.model.ReflectionLookup;
import bytesearch.core.world.World;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.6, only with --reflection: reflective lookups with constant arguments.
 * In a diff, lookups of target classes and members that the change removed; with --all, lookups of classes and
 * members that don't exist on the classpath.
 */
public final class ReflectionAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        if (!context.reflection()) {
            return AnalysisResult.of(List.of());
        }
        final LongAdder counter = new LongAdder();
        final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                .flatMap(info -> check(info, context, counter).stream())
                .toList();
        return context.wholeClasspath()
                ? new AnalysisResult(findings, 0, counter.intValue())
                : new AnalysisResult(findings, counter.intValue(), 0);
    }

    /** @param counter unknown lookups with --all, pre-existing problems otherwise */
    private static List<Finding> check(ClassInfo info, AnalysisContext context, LongAdder counter) {
        final List<Finding> findings = new ArrayList<>();
        for (final Reference ref : info.references()) {
            if (ref.kind() != ReferenceKind.REFLECTION) {
                continue;
            }
            final ReflectionFact fact = ReflectionFact.of(ref);
            if (fact.lookup() == ReflectionLookup.CLASS) {
                checkClassLookup(info, ref, fact, context, counter, findings);
            } else if (context.wholeClasspath()) {
                checkMemberLookup(info, ref, fact, context, counter, findings);
            } else {
                checkMemberLookupDiff(info, ref, fact, context, counter, findings);
            }
        }
        return findings;
    }

    private static void checkClassLookup(ClassInfo info, Reference ref, ReflectionFact fact,
                                         AnalysisContext context, LongAdder counter, List<Finding> findings) {
        final World world = context.newWorld();
        if (fact.classes().stream().anyMatch(name -> world.find(name) != null)) {
            return;
        }
        final String error = ReflectionApis.isBuiltIn(fact.api()) ? "java.lang.ClassNotFoundException" : null;
        final String classes = fact.classes().size() == 1 ? "class " + fact.classes().get(0)
                : "classes " + String.join(" / ", fact.classes());
        if (!context.wholeClasspath()) {
            final String removed = fact.classes().stream().filter(name -> isRemovedTargetClass(context, name))
                    .findFirst().orElse(null);
            if (removed != null) {
                findings.add(finding(info, ref, FindingCode.REFLECTION_CLASS_MISSING, Severity.ERROR, false,
                        fact.targetDisplay(), FindingFactory.artifactName(context.oldWorld().find(removed)), error,
                        api(fact) + " looks up " + classes + ", which " + (fact.classes().size() == 1
                                ? "was removed" : "no longer exist")));
            }
            return;
        }
        if (fact.classes().stream().allMatch(name -> isMissing(world, name))) {
            findings.add(finding(info, ref, FindingCode.REFLECTION_CLASS_MISSING, Severity.ERROR, false,
                    fact.targetDisplay(), null, error, api(fact) + " looks up " + classes + ", which "
                            + (fact.classes().size() == 1 ? "isn't" : "aren't") + " on the classpath"));
        } else {
            unknown(info, ref, fact, context, counter, findings);
        }
    }

    private static void checkMemberLookup(ClassInfo info, Reference ref, ReflectionFact fact,
                                          AnalysisContext context, LongAdder counter, List<Finding> findings) {
        final String className = fact.classes().get(0);
        final ClassInfo owner = context.newWorld().find(className);
        if (owner == null) {
            if (!context.newWorld().isDefinitelyMissing(className)) {
                unknown(info, ref, fact, context, counter, findings);
            }
            return;
        }
        switch (ReflectionLookups.member(context.newWorld(), owner, fact)) {
            case FOUND -> {
            }
            case UNKNOWN -> unknown(info, ref, fact, context, counter, findings);
            case MISSING -> findings.add(memberFinding(info, ref, fact, Severity.ERROR, false,
                    FindingFactory.artifactName(owner), "doesn't exist"));
        }
    }

    private static void checkMemberLookupDiff(ClassInfo info, Reference ref, ReflectionFact fact,
                                              AnalysisContext context, LongAdder preexisting,
                                              List<Finding> findings) {
        final String className = fact.classes().get(0);
        if (!context.isTargetClass(className)) {
            return;
        }
        final ClassInfo newOwner = context.newWorld().find(className);
        final ClassInfo oldOwner = context.oldWorld().find(className);
        if (newOwner == null || oldOwner == null
                || ReflectionLookups.member(context.newWorld(), newOwner, fact) != ReflectionLookups.Presence.MISSING) {
            return;
        }
        if (ReflectionLookups.member(context.oldWorld(), oldOwner, fact) == ReflectionLookups.Presence.FOUND) {
            findings.add(memberFinding(info, ref, fact, Severity.ERROR, false, FindingFactory.artifactName(newOwner),
                    "no longer exists"));
            return;
        }
        preexisting.increment();
        if (context.showPreexisting()) {
            findings.add(memberFinding(info, ref, fact, Severity.INFO, true, FindingFactory.artifactName(oldOwner),
                    "doesn't exist"));
        }
    }

    private static void unknown(ClassInfo info, Reference ref, ReflectionFact fact, AnalysisContext context,
                                LongAdder counter, List<Finding> findings) {
        counter.increment();
        if (context.showUnknown()) {
            findings.add(finding(info, ref, FindingCode.PLATFORM_UNKNOWN, Severity.INFO, false, fact.targetDisplay(),
                    null, null, api(fact) + " looks up " + fact.targetDisplay()
                            + ", which depends on classes that aren't on the classpath or platform"));
        }
    }

    private static Finding memberFinding(ClassInfo info, Reference ref, ReflectionFact fact, Severity severity,
                                         boolean preexisting, String targetArtifact, String state) {
        final boolean field = fact.lookup().isField();
        final String kind = fact.lookup() == ReflectionLookup.CONSTRUCTOR ? "constructor" : field ? "field" : "method";
        final String error = !ReflectionApis.isBuiltIn(fact.api()) ? null
                : field ? "java.lang.NoSuchFieldException" : "java.lang.NoSuchMethodException";
        return finding(info, ref, field ? FindingCode.REFLECTION_FIELD_MISSING : FindingCode.REFLECTION_METHOD_MISSING,
                severity, preexisting, fact.targetDisplay(), targetArtifact, error,
                api(fact) + " looks up " + kind + " " + fact.targetDisplay() + ", which " + state);
    }

    private static Finding finding(ClassInfo info, Reference ref, FindingCode code, Severity severity,
                                   boolean preexisting, String targetMember, String targetArtifact, String error,
                                   String message) {
        return FindingFactory.at(info, ref.fromMethod())
                .severity(severity)
                .code(code)
                .preexisting(preexisting)
                .lines(ref.line() > 0 ? List.of(ref.line()) : List.of())
                .targetArtifact(targetArtifact)
                .targetMember(targetMember)
                .expectedRuntimeError(error)
                .message(message)
                .via(ref.via().name())
                .build();
    }

    private static boolean isRemovedTargetClass(AnalysisContext context, String name) {
        if (!context.isTargetClass(name) || context.newWorld().find(name) != null) {
            return false;
        }
        final ClassInfo old = context.oldWorld().find(name);
        return old != null && context.oldTarget().contains(old.getArtifact());
    }

    /** Not found, and in a package the classpath owns. */
    private static boolean isMissing(World world, String name) {
        return world.find(name) == null && world.isDefinitelyMissing(name);
    }

    /** The API as {@code Class.getDeclaredField}, without its package. */
    private static String api(ReflectionFact fact) {
        return fact.api().substring(fact.api().lastIndexOf('/') + 1);
    }
}
