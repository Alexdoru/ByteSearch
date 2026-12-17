package bytesearch.analysis;

import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.world.World;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.11, only with --annotations: annotation uses in consumer classes, checked against the annotation types,
 * enums and classes they name. In a diff, problems that are new in NEW; with --all, element and value problems of
 * the annotation types the world resolves.
 */
public final class AnnotationAnalysis implements Analysis {

    private static final String RETENTION = "Ljava/lang/annotation/Retention;";

    @Override
    public AnalysisResult run(AnalysisContext context) {
        if (!context.annotations()) {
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

    /**
     * One annotation, or the default value of an element the consumer declares.
     *
     * @param annotation null for a default value
     * @param value      the default value; null for an annotation
     * @param topLevel   stored directly on the class, a member or a parameter, not nested in another annotation
     */
    private record Use(AnnotationInfo annotation, Object value, boolean topLevel, String display, MethodInfo method,
                       String site) {
    }

    /**
     * @param key         identifies the problem within its use, so OLD and NEW can be compared
     * @param typeLevel   the annotation type is missing or no longer an annotation
     * @param targetClass the class whose artifact the finding names
     */
    private record Problem(FindingCode code, String key, boolean typeLevel, String targetMember, String targetClass,
                           String text) {
    }

    /** @param counter unknown values with --all, pre-existing problems otherwise */
    private static List<Finding> check(ClassInfo info, AnalysisContext context, LongAdder counter) {
        final List<Finding> findings = new ArrayList<>();
        for (final Use use : uses(info)) {
            if (context.wholeClasspath()) {
                for (final Problem problem : problems(use, context.newWorld(), context)) {
                    if (problem.code() != FindingCode.PLATFORM_UNKNOWN) {
                        findings.add(finding(info, use, problem, severity(problem.code()), false, context));
                        continue;
                    }
                    counter.increment();
                    if (context.showUnknown()) {
                        findings.add(finding(info, use, problem, Severity.INFO, false, context));
                    }
                }
                continue;
            }
            final List<Problem> newProblems = problems(use, context.newWorld(), context);
            if (newProblems.isEmpty()) {
                continue;
            }
            final List<Problem> oldProblems = problems(use, context.oldWorld(), context);
            final boolean brokenInOld = oldProblems.stream().anyMatch(Problem::typeLevel);
            final Set<String> oldKeys = new HashSet<>();
            oldProblems.forEach(problem -> oldKeys.add(problem.key()));
            for (final Problem problem : newProblems) {
                if (!brokenInOld && !oldKeys.contains(problem.key())) {
                    findings.add(finding(info, use, problem, severity(problem.code()), false, context));
                    continue;
                }
                counter.increment();
                if (context.showPreexisting()) {
                    findings.add(finding(info, use, problem, Severity.INFO, true, context));
                }
            }
        }
        return findings;
    }

    private static List<Use> uses(ClassInfo info) {
        final List<Use> uses = new ArrayList<>();
        final String name = info.getName();
        addUses(uses, info.getAnnotations(), null, "on class " + name);
        for (final FieldInfo field : info.getFields()) {
            addUses(uses, field.annotations(), null, "on field " + name + "." + field.name());
        }
        final boolean annotationType = (info.getAccess() & Opcodes.ACC_ANNOTATION) != 0;
        for (final MethodInfo method : info.getMethods()) {
            final String methodName = name + "." + method.name() + method.desc();
            addUses(uses, method.annotations(), method, "on method " + methodName);
            for (int i = 0; i < method.parameterAnnotations().size(); i++) {
                addUses(uses, method.parameterAnnotations().get(i), method, "on parameter " + i + " of " + methodName);
            }
            if (annotationType && method.annotationDefault() != null) {
                uses.add(new Use(null, method.annotationDefault(), false, "the default value",
                        method, "of " + name + "." + method.name() + "()"));
            }
        }
        return uses;
    }

    private static void addUses(List<Use> uses, List<AnnotationInfo> annotations, MethodInfo method, String site) {
        for (final AnnotationInfo annotation : annotations) {
            addUse(uses, annotation, true, "@" + internalName(annotation.desc()), method, site);
        }
    }

    /** Adds the annotation and, as uses of their own, the annotations nested in its values. */
    private static void addUse(List<Use> uses, AnnotationInfo annotation, boolean topLevel, String display,
                               MethodInfo method, String site) {
        uses.add(new Use(annotation, null, topLevel, display, method, site));
        for (final Map.Entry<String, Object> entry : annotation.values().entrySet()) {
            addNested(uses, entry.getValue(), display + "." + entry.getKey(), method, site);
        }
    }

    private static void addNested(List<Use> uses, Object value, String path, MethodInfo method, String site) {
        if (value instanceof AnnotationInfo nested) {
            addUse(uses, nested, false, "@" + internalName(nested.desc()) + " in " + path, method, site);
        } else if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                addNested(uses, list.get(i), path + "[" + i + "]", method, site);
            }
        }
    }

    private static List<Problem> problems(Use use, World world, AnalysisContext context) {
        final List<Problem> problems = new ArrayList<>();
        if (use.annotation() == null) {
            valueProblems(use.value(), true, world, context, problems);
            return problems;
        }
        final String type = internalName(use.annotation().desc());
        final ClassInfo info = world.find(type);
        final boolean isAnnotation = info != null && (info.getAccess() & Opcodes.ACC_ANNOTATION) != 0;
        if (context.wholeClasspath() && !isAnnotation) {
            return problems;
        }
        if (context.wholeClasspath() || context.isTargetClass(type)) {
            if (info == null) {
                problems.add(new Problem(FindingCode.ANNOTATION_TYPE_MISSING, "type", true, type, type,
                        "annotation type " + type + " is missing"));
                return problems;
            }
            if (!isAnnotation) {
                problems.add(new Problem(FindingCode.ANNOTATION_TYPE_CHANGED, "type", true, type, type,
                        type + " isn't an annotation interface"));
                return problems;
            }
            if (!context.wholeClasspath() && use.topLevel() && use.annotation().visible()
                    && !"RUNTIME".equals(retention(info))) {
                problems.add(new Problem(FindingCode.ANNOTATION_RETENTION_CHANGED, "retention", false, type, type,
                        type + " has " + retention(info) + " retention, so reflection doesn't see this annotation"));
            }
            elementProblems(use.annotation(), info, problems);
        }
        for (final Object value : use.annotation().values().values()) {
            valueProblems(value, false, world, context, problems);
        }
        return problems;
    }

    private static void elementProblems(AnnotationInfo annotation, ClassInfo type, List<Problem> problems) {
        final String typeName = type.getName();
        for (final Map.Entry<String, Object> entry : annotation.values().entrySet()) {
            final String name = entry.getKey();
            final MethodInfo element = element(type, name);
            if (element == null) {
                problems.add(new Problem(FindingCode.ANNOTATION_ELEMENT_MISSING, "element " + name, false,
                        typeName + "." + name, typeName, "element " + name + "() is missing from " + typeName));
            } else if (!matches(entry.getValue(), Type.getReturnType(element.desc()).getDescriptor())) {
                problems.add(new Problem(FindingCode.ANNOTATION_ELEMENT_TYPE_MISMATCH, "type of " + name, false,
                        typeName + "." + name, typeName, "the value of element " + name + "() doesn't match its type "
                        + Type.getReturnType(element.desc()).getClassName()));
            }
        }
        for (final MethodInfo method : type.getMethods()) {
            if (isElement(method) && method.isAbstract() && method.annotationDefault() == null
                    && !annotation.values().containsKey(method.name())) {
                problems.add(new Problem(FindingCode.ANNOTATION_ELEMENT_REQUIRED, "required " + method.name(), false,
                        typeName + "." + method.name(), typeName,
                        "element " + method.name() + "() isn't set and has no default"));
            }
        }
    }

    /**
     * Enum constants and classes named by a value, in arrays too.
     *
     * @param intoAnnotations also walk nested annotations, which are otherwise checked as uses of their own
     */
    private static void valueProblems(Object value, boolean intoAnnotations, World world, AnalysisContext context,
                                      List<Problem> problems) {
        if (value instanceof AnnotationInfo.EnumValue enumValue) {
            enumProblem(enumValue, world, context, problems);
        } else if (value instanceof AnnotationInfo.TypeValue typeValue) {
            classProblem(typeValue, world, context, problems);
        } else if (value instanceof List<?> list) {
            for (final Object item : list) {
                valueProblems(item, intoAnnotations, world, context, problems);
            }
        } else if (intoAnnotations && value instanceof AnnotationInfo nested) {
            for (final Object item : nested.values().values()) {
                valueProblems(item, true, world, context, problems);
            }
        }
    }

    private static void enumProblem(AnnotationInfo.EnumValue value, World world, AnalysisContext context,
                                    List<Problem> problems) {
        final String enumName = internalName(value.desc());
        if (!context.wholeClasspath() && !context.isTargetClass(enumName)) {
            return;
        }
        final String constant = enumName + "." + value.value();
        final ClassInfo info = world.find(enumName);
        if (info == null) {
            problems.add(context.wholeClasspath() && !world.isDefinitelyMissing(enumName)
                    ? unknown(constant, enumName)
                    : new Problem(FindingCode.ANNOTATION_ENUM_CONSTANT_MISSING, "enum " + constant, false, constant,
                    enumName, "enum " + enumName + " of constant " + value.value() + " is missing"));
        } else if (info.findField(value.value(), value.desc()) == null) {
            problems.add(new Problem(FindingCode.ANNOTATION_ENUM_CONSTANT_MISSING, "enum " + constant, false,
                    constant, enumName, "enum constant " + constant + " is missing"));
        }
    }

    private static void classProblem(AnnotationInfo.TypeValue value, World world, AnalysisContext context,
                                     List<Problem> problems) {
        Type type = Type.getType(value.desc());
        if (type.getSort() == Type.ARRAY) {
            type = type.getElementType();
        }
        if (type.getSort() != Type.OBJECT) {
            return;
        }
        final String name = type.getInternalName();
        if ((!context.wholeClasspath() && !context.isTargetClass(name)) || world.find(name) != null) {
            return;
        }
        problems.add(context.wholeClasspath() && !world.isDefinitelyMissing(name)
                ? unknown(name, name)
                : new Problem(FindingCode.ANNOTATION_CLASS_VALUE_MISSING, "class " + name, false, name, name,
                "class " + name + " is missing"));
    }

    private static Problem unknown(String targetMember, String missingClass) {
        return new Problem(FindingCode.PLATFORM_UNKNOWN, "unknown " + targetMember, false, targetMember,
                missingClass, "names " + targetMember + ", which depends on " + missingClass
                + ", which isn't on the classpath or platform");
    }

    /**
     * Whether a stored value can be read as the element's type. A single value doesn't match an array type: javac
     * always stores arrays for array elements, and the JDK's AnnotationParser rejects a single value for one.
     */
    private static boolean matches(Object value, String desc) {
        if (desc.startsWith("[")) {
            final String component = desc.substring(1);
            return value instanceof List<?> list && list.stream().allMatch(item -> matchesSingle(item, component));
        }
        return matchesSingle(value, desc);
    }

    private static boolean matchesSingle(Object value, String desc) {
        return switch (desc) {
            case "Z" -> value instanceof Boolean;
            case "B" -> value instanceof Byte;
            case "C" -> value instanceof Character;
            case "S" -> value instanceof Short;
            case "I" -> value instanceof Integer;
            case "J" -> value instanceof Long;
            case "F" -> value instanceof Float;
            case "D" -> value instanceof Double;
            case "Ljava/lang/String;" -> value instanceof String;
            case "Ljava/lang/Class;" -> value instanceof AnnotationInfo.TypeValue;
            default -> value instanceof AnnotationInfo.EnumValue enumValue && enumValue.desc().equals(desc)
                    || value instanceof AnnotationInfo annotation && annotation.desc().equals(desc);
        };
    }

    private static MethodInfo element(ClassInfo type, String name) {
        for (final MethodInfo method : type.getMethods()) {
            if (isElement(method) && method.name().equals(name)) {
                return method;
            }
        }
        return null;
    }

    private static boolean isElement(MethodInfo method) {
        return !method.isStatic() && method.desc().startsWith("()");
    }

    /** The annotation type's retention policy; CLASS without {@code @Retention}, as in the JLS. */
    private static String retention(ClassInfo type) {
        for (final AnnotationInfo annotation : type.getAnnotations()) {
            if (annotation.desc().equals(RETENTION)
                    && annotation.values().get("value") instanceof AnnotationInfo.EnumValue policy) {
                return policy.value();
            }
        }
        return "CLASS";
    }

    private static Finding finding(ClassInfo info, Use use, Problem problem, Severity severity, boolean preexisting,
                                   AnalysisContext context) {
        String targetArtifact = FindingFactory.artifactName(context.newWorld().find(problem.targetClass()));
        if (targetArtifact == null && context.oldWorld() != null) {
            targetArtifact = FindingFactory.artifactName(context.oldWorld().find(problem.targetClass()));
        }
        return FindingFactory.at(info, use.method())
                .severity(severity)
                .code(problem.code())
                .preexisting(preexisting)
                .lines(List.of())
                .targetArtifact(targetArtifact)
                .targetMember(problem.targetMember())
                .expectedRuntimeError(problem.code() == FindingCode.PLATFORM_UNKNOWN ? null
                        : runtimeError(problem.code()))
                .message(use.display() + " " + use.site() + ": " + problem.text())
                .build();
    }

    private static Severity severity(FindingCode code) {
        return runtimeError(code) == null ? Severity.WARNING : Severity.ERROR;
    }

    /** Null for the codes that make reflection silently miss an annotation or value (SPEC §A4.11). */
    private static String runtimeError(FindingCode code) {
        return switch (code) {
            case ANNOTATION_ELEMENT_TYPE_MISMATCH -> "java.lang.annotation.AnnotationTypeMismatchException";
            case ANNOTATION_ELEMENT_REQUIRED -> "java.lang.annotation.IncompleteAnnotationException";
            case ANNOTATION_ENUM_CONSTANT_MISSING -> "java.lang.EnumConstantNotPresentException";
            case ANNOTATION_CLASS_VALUE_MISSING -> "java.lang.TypeNotPresentException";
            default -> null;
        };
    }

    private static String internalName(String desc) {
        return Type.getType(desc).getInternalName();
    }
}
