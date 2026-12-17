package bytesearch.config;

import bytesearch.core.load.ReflectionApi;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.ReflectionLookup;
import bytesearch.core.pattern.MemberPattern;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads config files and merges them in order: lists are concatenated, later severity overrides win. */
public final class ConfigLoader {

    private ConfigLoader() {
    }

    public static Config load(List<Path> files) {
        final List<Config.IgnoreRule> ignore = new ArrayList<>();
        final Map<FindingCode, Severity> severity = new LinkedHashMap<>();
        final List<String> ignorePackages = new ArrayList<>();
        final List<ReflectionApi> reflectionApis = new ArrayList<>();
        for (final Path file : files) {
            final RawConfig raw = read(file);
            if (raw.ignore != null) {
                for (final RawIgnore entry : raw.ignore) {
                    ignore.add(toRule(file, entry));
                }
            }
            if (raw.severity != null) {
                raw.severity.forEach((code, value) -> severity.put(code(file, code), severity(file, value)));
            }
            if (raw.ignorePackages != null) {
                ignorePackages.addAll(raw.ignorePackages);
            }
            if (raw.reflectionApis != null) {
                for (final RawReflectionApi api : raw.reflectionApis) {
                    reflectionApis.add(toApi(file, api));
                }
            }
        }
        return new Config(ignore, severity, ignorePackages, reflectionApis);
    }

    private static RawConfig read(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            final RawConfig raw = new Gson().fromJson(reader, RawConfig.class);
            return raw == null ? new RawConfig() : raw;
        } catch (IOException | JsonParseException e) {
            throw new UsageException("Cannot read config file " + file + ": " + e.getMessage());
        }
    }

    private static Config.IgnoreRule toRule(Path file, RawIgnore entry) {
        final MemberPattern target;
        try {
            target = entry.target == null ? null : MemberPattern.parse(entry.target);
        } catch (IllegalArgumentException e) {
            throw new UsageException(file + ": invalid ignore target: " + e.getMessage());
        }
        return new Config.IgnoreRule(entry.code == null ? null : code(file, entry.code), entry.consumerArtifact,
                target, entry.reason);
    }

    private static ReflectionApi toApi(Path file, RawReflectionApi api) {
        if (api.owner == null || api.name == null || api.kind == null) {
            throw new UsageException(file + ": reflectionApis entries need \"owner\", \"name\" and \"kind\"");
        }
        final String where = file + ": reflectionApis entry " + api.owner + "." + api.name;
        if (api.nameArgs == null || api.nameArgs.isEmpty() || api.nameArgs.stream().anyMatch(i -> i == null || i < 0)) {
            throw new UsageException(where + " needs \"nameArgs\" with argument indexes");
        }
        final ReflectionLookup lookup = switch (api.kind) {
            case "class" -> ReflectionLookup.CLASS;
            case "field" -> Boolean.TRUE.equals(api.declared)
                    ? ReflectionLookup.DECLARED_FIELD : ReflectionLookup.FIELD;
            case "method" -> Boolean.TRUE.equals(api.declared)
                    ? ReflectionLookup.DECLARED_METHOD : ReflectionLookup.METHOD;
            default -> throw new UsageException(where + ": \"kind\" must be class, field or method, not " + api.kind);
        };
        if (lookup == ReflectionLookup.CLASS) {
            if (api.classArg != null || api.declared != null || api.paramTypesArg != null) {
                throw new UsageException(where + ": \"classArg\", \"declared\" and \"paramTypesArg\" don't apply to"
                        + " kind class");
            }
        } else if (api.classArg == null || api.classArg < 0) {
            throw new UsageException(where + " needs \"classArg\", the index of its Class argument");
        }
        if (api.paramTypesArg != null && (!lookup.isMethod() || api.paramTypesArg < 0)) {
            throw new UsageException(where + ": \"paramTypesArg\" needs kind method and an argument index");
        }
        return new ReflectionApi(api.owner.replace('.', '/'), api.name, api.desc, lookup,
                api.classArg == null ? -1 : api.classArg, api.nameArgs,
                api.paramTypesArg == null ? -1 : api.paramTypesArg, -1, -1);
    }

    private static FindingCode code(Path file, String code) {
        try {
            return FindingCode.valueOf(code.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new UsageException(file + ": unknown finding code " + code);
        }
    }

    private static Severity severity(Path file, String value) {
        try {
            return Severity.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new UsageException(file + ": unknown severity " + value);
        }
    }

    private static final class RawConfig {
        private List<RawIgnore> ignore;
        private Map<String, String> severity;
        private List<String> ignorePackages;
        private List<RawReflectionApi> reflectionApis;
    }

    private static final class RawIgnore {
        private String code;
        private String consumerArtifact;
        private String target;
        private String reason;
    }

    private static final class RawReflectionApi {
        private String owner;
        private String name;
        private String desc;
        private String kind;
        private Boolean declared;
        private Integer classArg;
        private List<Integer> nameArgs;
        private Integer paramTypesArg;
    }
}
