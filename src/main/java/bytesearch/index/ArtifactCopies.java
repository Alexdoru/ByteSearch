package bytesearch.index;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;

import java.nio.file.Path;

final class ArtifactCopies {

    private ArtifactCopies() {
    }

    /**
     * Copies an artifact and the jars nested in it under a new file name and origin, with default identity.
     * Classes are copied too, since each points to its artifact.
     */
    static Artifact rebind(Artifact source, Path path, String fileName, String origin, Artifact parent) {
        final Artifact copy = new Artifact(path, fileName, origin, parent, source.getSha256());
        copy.setPool(source.getPool());
        source.getMixinConfigs().forEach(copy::addMixinConfig);
        for (final ClassInfo info : source.classes()) {
            copy.addClass(new ClassInfo(copy, info.getName(), info.getAccess(), info.getMajorVersion(),
                    info.getSuperName(), info.getInterfaces(), info.getSourceFile(), info.getNestHost(),
                    info.getNestMembers(), info.getFields(), info.getMethods(), info.getAnnotations()));
        }
        for (final Artifact child : source.getChildren()) {
            final String childOrigin = origin + child.getOrigin().substring(source.getOrigin().length());
            rebind(child, path, child.getFileName(), childOrigin, copy);
        }
        return copy;
    }
}
