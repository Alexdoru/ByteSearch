package bytesearch.index;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.Reference;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Compares artifacts by everything an analysis can see. */
final class IndexAssertions {

    private IndexAssertions() {
    }

    static void assertSameArtifacts(List<Artifact> expected, List<Artifact> actual) {
        assertEquals(expected.size(), actual.size(), "artifact count");
        for (int i = 0; i < expected.size(); i++) {
            assertSameArtifact(expected.get(i), actual.get(i));
        }
    }

    static void assertSameArtifact(Artifact expected, Artifact actual) {
        final String where = expected.getOrigin();
        assertEquals(expected.getFileName(), actual.getFileName(), where);
        assertEquals(expected.getOrigin(), actual.getOrigin(), where);
        assertEquals(expected.getSha256(), actual.getSha256(), where);
        assertEquals(expected.getName(), actual.getName(), where);
        assertEquals(expected.getVersion(), actual.getVersion(), where);
        assertEquals(expected.getSourceUrlTemplate(), actual.getSourceUrlTemplate(), where);
        assertEquals(expected.getAttributes(), actual.getAttributes(), where);
        assertEquals(expected.getRefmap(), actual.getRefmap(), where);
        assertEquals(describe(expected), describe(actual), where);
        assertSameArtifacts(expected.getChildren(), actual.getChildren());
    }

    private static List<String> describe(Artifact artifact) {
        final List<String> lines = new ArrayList<>();
        for (final ClassInfo info : artifact.classes()) {
            lines.add("class " + info.getName() + " access=" + info.getAccess() + " major=" + info.getMajorVersion()
                    + " super=" + info.getSuperName() + " interfaces=" + info.getInterfaces()
                    + " source=" + info.getSourceFile() + " nestHost=" + info.getNestHost()
                    + " nestMembers=" + info.getNestMembers() + " annotations=" + info.getAnnotations());
            info.getFields().forEach(field -> lines.add("  field " + field));
            for (final MethodInfo method : info.getMethods()) {
                lines.add("  method " + method.name() + method.desc() + " access=" + method.access()
                        + " annotations=" + method.annotations()
                        + " parameterAnnotations=" + method.parameterAnnotations()
                        + " default=" + method.annotationDefault());
                for (final Reference ref : info.references(method)) {
                    lines.add("    " + ref.kind() + " " + ref.owner() + " " + ref.name() + " " + ref.desc()
                            + " op=" + ref.opcode() + " itf=" + ref.itf() + " via=" + ref.via() + " role=" + ref.role()
                            + " lambda=" + ref.lambdaSite() + " line=" + ref.line());
                }
            }
        }
        return lines;
    }
}
