package bytesearch.core.load;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JdkClassSourceTest {

    private final JdkClassSource jdk = new JdkClassSource(null);

    @Test
    void findsClassesInPackagesListedUnderSeveralModules() {
        assertEquals("java/awt/Color", jdk.find("java/awt/Color").getName());
        assertEquals("java/awt/datatransfer/Clipboard", jdk.find("java/awt/datatransfer/Clipboard").getName());
        assertEquals("java/lang/String", jdk.find("java/lang/String").getName());
    }

    @Test
    void unknownClassIsNotFound() {
        assertNull(jdk.find("java/awt/DoesNotExist"));
    }
}
