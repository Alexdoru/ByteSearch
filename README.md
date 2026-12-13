# ByteSearch

ByteSearch is a static bytecode analysis tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

Status: milestone M2. `check-linkage-errors` reports what a change to one artifact breaks in the others:
- references (calls, field accesses, type uses, method handles, invokedynamic and ConstantDynamic),
- class hierarchies (final classes and methods, new abstract methods, overrides that stopped overriding),
- references from the changed artifact into older versions of its dependencies (outgoing check),
- optionally, Mixins into the changed artifact (`--mixins`).

It can also check a whole classpath (`--all`). Reports come as text, markdown or JSON, and a config file can ignore
findings or change their severity. Index files, `search` and the reflection heuristics come in later milestones.

## Build

```
./gradlew build
```

produces `build/libs/bytesearch-<version>-all.jar` (needs Java 17+ to run).

## check-linkage-errors

```
java -jar bytesearch-<version>-all.jar check-linkage-errors \
  --classpath path/to/other/jars \
  --new build/libs/my-artifact.jar \
  [--old base/build/libs/my-artifact.jar] \
  [--platform path/to/platform/jars] \
  [--metadata metadata.json] [--config bytesearch.json] \
  [--mixins] \
  [--format text|markdown|json [--output <file>]]...
```

- `--classpath` (`-cp`): files or directories; a directory is scanned non-recursively, `dir/**` recursively. Jars
  nested in jars are checked too.
- `--new`: the changed artifact. The classpath artifact it replaces is found by shared class names (or name it with
  `--target <name>`) and removed from the classpath.
- `--old`: the artifact before the change. Defaults to the version found on the classpath.
- `--platform`: classes the runtime provides that aren't on the classpath. Without them, references that reach such
  classes can only be reported as warnings.
- `--mixins`: also check Mixins (SpongePowered Mixin, MixinExtras) that target the changed artifact, and the changed
  artifact's own mixins into others.
- `--no-outgoing`: skip the check of references from the changed artifact into other artifacts.
- `--show-preexisting`: also list problems that already existed with the old version (counted either way).
- `--config <file>...`: config files (`bytesearch.json`), merged in order; see below.
- `--format`/`--output` pairs may be repeated, e.g. `--format markdown --output report.md --format json --output
  report.json`. `--markdown-limit <chars>` caps markdown size (default 60000, fits a GitHub comment).
- `--fail-on error|warning|never` (default `error`); `--ignore-package <prefix>`; `--jdk8-rt <rt.jar>`;
  `--verbose` prints timings and packages defined by several artifacts.

Exit codes: `0` no failing findings, `1` failing findings, `2` usage or internal error.

### Whole classpath

```
java -jar bytesearch-<version>-all.jar check-linkage-errors --all --classpath "path/to/jars/**" [--mixins] [--show-unknown]
```

lists everything that's already broken in a set of jars. References that can't be decided (for example into classes
that aren't on the classpath) are counted as unknown, and listed with `--show-unknown`.

### Config file

```json
{
  "ignore": [
    { "code": "MISSING_METHOD", "consumerArtifact": "SomeArtifact", "target": "com/example/Foo#bar*", "reason": "fix pending, see #123" }
  ],
  "severity": { "OVERRIDE_LOST": "INFO" },
  "ignorePackages": ["shadow/", "com/google/"]
}
```

Ignored findings still appear in reports, marked as ignored with their reason, but never fail the run.

### Self-consistency check

Running with the same jar as `--old` and `--new` over a real classpath must report zero errors:

```
java -jar bytesearch-<version>-all.jar check-linkage-errors -cp path/to/jars \
  --new path/to/jars/some-artifact.jar --old path/to/jars/some-artifact.jar --mixins
```
