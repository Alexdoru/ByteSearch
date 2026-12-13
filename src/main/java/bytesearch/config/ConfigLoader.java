package bytesearch.config;

import bytesearch.core.load.UsageException;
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
        final List<Config.ReflectionApi> reflectionApis = new ArrayList<>();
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
                    if (api.owner == null || api.name == null) {
                        throw new UsageException(file + ": reflectionApis entries need \"owner\" and \"name\"");
                    }
                    reflectionApis.add(new Config.ReflectionApi(api.owner.replace('.', '/'), api.name, api.desc,
                            api.classArg == null ? -1 : api.classArg,
                            api.nameArgs == null ? List.of() : api.nameArgs));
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
        private Integer classArg;
        private List<Integer> nameArgs;
    }
}
