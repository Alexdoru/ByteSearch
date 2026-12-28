package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Descriptors;
import bytesearch.core.model.MemberInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.resolve.Outcome;
import bytesearch.core.world.World;
import bytesearch.report.Finding;
import bytesearch.report.Severity;

import java.util.List;

final class FindingFactory {

    private FindingFactory() {
    }

    /** A builder with the consumer side filled in; method may be null for class-level findings. */
    static Finding.Builder at(ClassInfo consumer, MemberInfo method) {
        final Artifact artifact = consumer.getArtifact();
        return Finding.builder()
                .consumerArtifact(artifact.getName())
                .consumerVersion(artifact.getVersion())
                .consumerClass(consumer.getName())
                .consumerMethod(method == null ? null : method.name() + method.desc())
                .sourceFile(consumer.getSourceFile());
    }

    /** A builder with the consumer side, the lines and the target member of a reference filled in. */
    static Finding.Builder at(Reference ref) {
        return at(ref.fromClass(), ref.fromMethod())
                .lines(ref.line() > 0 ? List.of(ref.line()) : List.of())
                .targetMember(ref.targetDisplay())
                .via(ref.via().name());
    }

    static Finding reference(Reference ref, Outcome outcome, Severity severity, boolean preexisting,
                             String targetArtifact) {
        return at(ref)
                .severity(severity)
                .code(outcome.code())
                .preexisting(preexisting)
                .targetArtifact(targetArtifact)
                .expectedRuntimeError(outcome.runtimeError())
                .message(outcome.message())
                .build();
    }

    static String artifactName(ClassInfo info) {
        return info == null ? null : info.getArtifact().getName();
    }

    /** The artifact defining a reference owner (the element class for arrays), or null. */
    static String ownerArtifact(World world, String owner) {
        final String className = Descriptors.elementClass(owner);
        return className == null ? null : artifactName(world.find(className));
    }
}
