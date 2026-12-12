package bytesearch;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public final class ToolInfo {

    private static final String VERSION = readVersion();

    private ToolInfo() {
    }

    public static String version() {
        return VERSION;
    }

    private static String readVersion() {
        try (InputStream in = ToolInfo.class.getResourceAsStream("/bytesearch/version.properties")) {
            if (in == null) {
                return "unknown";
            }
            final Properties properties = new Properties();
            properties.load(in);
            return properties.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }
}
