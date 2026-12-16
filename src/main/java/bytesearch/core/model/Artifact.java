package bytesearch.core.model;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One loaded jar. Identity (name, version, sourceUrlTemplate, attributes) defaults to the file name and can be
 * replaced from the metadata file.
 */
public final class Artifact {

    private final Path path;
    private final String fileName;
    private final String origin;
    private final Artifact parent;
    private final String sha256;
    private final Map<String, ClassInfo> classes = new LinkedHashMap<>();
    private final List<Artifact> children = new ArrayList<>();
    /** Mixin refmap "mappings" of this jar: mixin class (internal name) → annotation string → remapped string. */
    private final Map<String, Map<String, String>> refmap = new LinkedHashMap<>();
    private String[] pool = new String[0];
    private String name;
    private String version;
    private String sourceUrlTemplate;
    private Map<String, String> attributes = Map.of();

    public Artifact(Path path, String fileName, String origin, Artifact parent, String sha256) {
        this.path = path;
        this.fileName = fileName;
        this.origin = origin;
        this.parent = parent;
        this.sha256 = sha256;
        this.name = stripExtension(fileName);
        if (parent != null) {
            parent.children.add(this);
        }
    }

    public static Artifact synthetic(String name) {
        return new Artifact(null, name, name, null, null);
    }

    private static String stripExtension(String fileName) {
        final int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    public ClassInfo find(String className) {
        return classes.get(className);
    }

    /** @return false if a class with that name was already added */
    public boolean addClass(ClassInfo info) {
        return classes.putIfAbsent(info.getName(), info) == null;
    }

    public Collection<ClassInfo> classes() {
        return Collections.unmodifiableCollection(classes.values());
    }

    /** This artifact and every jar nested in it, recursively, outer first. */
    public List<Artifact> withDescendants() {
        final List<Artifact> result = new ArrayList<>();
        result.add(this);
        for (final Artifact child : children) {
            result.addAll(child.withDescendants());
        }
        return result;
    }

    /** Keeps the first mapping when several refmaps of the jar map the same string. */
    public void addRefmapEntry(String mixinClass, String reference, String remapped) {
        refmap.computeIfAbsent(mixinClass, k -> new LinkedHashMap<>()).putIfAbsent(reference, remapped);
    }

    /**
     * @return the refmap's translation of an annotation string of the mixin class, or null if there is none.
     * Mixin's annotation processor writes refmap keys with all whitespace removed, so the lookup does too.
     */
    public String remap(String mixinClass, String reference) {
        final Map<String, String> mappings = refmap.get(mixinClass);
        return mappings == null ? null : mappings.get(reference.replaceAll("\\s", ""));
    }

    public void applyIdentity(String newName, String newVersion, String newSourceUrlTemplate,
                              Map<String, String> newAttributes) {
        if (newName != null && !newName.isEmpty()) {
            this.name = newName;
        }
        this.version = newVersion;
        this.sourceUrlTemplate = newSourceUrlTemplate;
        this.attributes = newAttributes == null ? Map.of() : Map.copyOf(newAttributes);
    }

    @Override
    public String toString() {
        return name + " (" + origin + ")";
    }

    public Path getPath() {
        return path;
    }

    public String getFileName() {
        return fileName;
    }

    public String getOrigin() {
        return origin;
    }

    public Artifact getParent() {
        return parent;
    }

    public String getSha256() {
        return sha256;
    }

    public List<Artifact> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public Map<String, Map<String, String>> getRefmap() {
        return Collections.unmodifiableMap(refmap);
    }

    public String[] getPool() {
        return pool;
    }

    public void setPool(String[] pool) {
        this.pool = pool;
    }

    public String getName() {
        return name;
    }

    public String getVersion() {
        return version;
    }

    public String getSourceUrlTemplate() {
        return sourceUrlTemplate;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }
}
