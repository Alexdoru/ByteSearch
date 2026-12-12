package bytesearch.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

public final class JsonRenderer implements Renderer {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    @Override
    public String render(Report report) {
        return GSON.toJson(report) + System.lineSeparator();
    }
}
