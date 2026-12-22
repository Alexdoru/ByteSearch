package bytesearch.analysis;

import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JarInputs;
import bytesearch.core.load.ReflectionApi;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.index.ArtifactReplacement;
import bytesearch.index.IndexData;
import bytesearch.index.IndexEntry;
import bytesearch.index.IndexFormat;
import bytesearch.index.IndexHeader;
import bytesearch.index.IndexSummary;
import bytesearch.metadata.MetadataFile;
import bytesearch.metadata.MetadataLoader;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * The classpath and platform artifacts of a run, from jars, an index file, or both (SPEC §A4.1): a jar replaces the
 * index artifacts with the same name, in their place, so lookup order stays the same.
 */
final class ClasspathSources {

    private ClasspathSources() {
    }

    /**
     * @param index         the index file's header, or null without --index
     * @param indexSummary  the index file's summary, or null without --index
     * @param classpathJars the --classpath artifacts parsed from jars
     * @param platformJars  the --platform artifacts parsed from jars
     */
    record Loaded(List<Artifact> classpath, List<Artifact> platform, IndexHeader index, IndexSummary indexSummary,
                  List<Artifact> classpathJars, List<Artifact> platformJars) {
    }

    /**
     * @param metadata       applied to the --classpath jars only; index artifacts keep the identity they were indexed
     *                       with
     * @param reflectionApis the config's reflection APIs that are checked: the index file must hold their facts
     */
    static Loaded load(List<String> classpathArgs, List<String> platformArgs, Path indexFile, MetadataFile metadata,
                       List<ReflectionApi> reflectionApis, ArtifactLoader loader, Diagnostics diagnostics) {
        final IndexFormat format = IndexFormat.current();
        final IndexSummary summary = indexFile == null ? null : format.summary(indexFile);
        if (summary != null) {
            requireReflectionApis(indexFile, summary.header(), reflectionApis);
        }
        final List<Artifact> classpathJars = loader.loadAll(JarInputs.expand(classpathArgs));
        final List<Artifact> platformJars = loader.loadAll(JarInputs.expand(platformArgs));
        MetadataLoader.apply(metadata, TargetDetector.flatten(classpathJars), diagnostics);
        if (summary == null) {
            return new Loaded(classpathJars, platformJars, null, null, classpathJars, platformJars);
        }
        final Set<String> classpathNames = ArtifactReplacement.names(classpathJars);
        final Set<String> platformNames = ArtifactReplacement.names(platformJars);
        final IndexData data = format.read(indexFile, entry -> !(entry.role() == IndexEntry.Role.PLATFORM
                ? platformNames : classpathNames).contains(entry.name()));
        return new Loaded(
                ArtifactReplacement.merge(summary.entries(), IndexEntry.Role.CLASSPATH, data.classpath(), classpathJars),
                ArtifactReplacement.merge(summary.entries(), IndexEntry.Role.PLATFORM, data.platform(), platformJars),
                data.header(), summary, classpathJars, platformJars);
    }

    /** Facts are extracted when indexing, so an API the index file wasn't built with has none in it. */
    private static void requireReflectionApis(Path indexFile, IndexHeader header, List<ReflectionApi> apis) {
        if (apis.isEmpty()) {
            return;
        }
        final Gson gson = new Gson();
        final JsonArray indexed = header.reflectionApis() == null ? new JsonArray()
                : JsonParser.parseString(header.reflectionApis()).getAsJsonArray();
        final List<String> missing = apis.stream()
                .filter(api -> !indexed.contains(gson.toJsonTree(api)))
                .map(ReflectionApi::display)
                .toList();
        if (!missing.isEmpty()) {
            throw new UsageException("Index file " + indexFile + " was built without the reflectionApis "
                    + String.join(", ", missing) + ": rebuild it with the same --config files (index --config ...)");
        }
    }
}
