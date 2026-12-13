# ByteSearch

ByteSearch is a static bytecode analysis tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

Status: milestone M3. `check-linkage-errors` reports what a change to one artifact breaks in the others:
- references (calls, field accesses, type uses, method handles, invokedynamic and ConstantDynamic),
- class hierarchies (final classes and methods, new abstract methods, overrides that stopped overriding),
- references from the changed artifact into older versions of its dependencies (outgoing check),
- optionally, Mixins into the changed artifact (`--mixins`).

It can also check a whole classpath (`--all`). Reports come as text, markdown or JSON, and a config file can ignore
findings or change their severity. A classpath can be indexed once into an index file, so CI runs read one file
instead of hundreds of jars. `search` and the reflection heuristics come in later milestones.

## Build

```
./gradlew build
```

produces `build/libs/bytesearch-<version>-all.jar` (needs Java 17+ to run).

## check-linkage-errors

```
java -jar bytesearch-<version>-all.jar check-linkage-errors \
  (--classpath path/to/other/jars | --index deps.bsindex) \
  --new build/libs/my-artifact.jar \
  [--old base/build/libs/my-artifact.jar] \
  [--platform path/to/platform/jars] \
  [--metadata metadata.json] [--config bytesearch.json] \
  [--mixins] \
  [--format text|markdown|json [--output <file>]]...
```

- `--classpath` (`-cp`): files or directories; a directory is scanned non-recursively, `dir/**` recursively. Jars
  nested in jars are checked too.
- `--index`: an index file (see below) instead of, or together with, `--classpath`. Jars given with `--classpath`
  replace the index artifacts with the same name.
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

## Index files

Parsing a few hundred jars in every CI run is slow, so a classpath (and its platform classes) can be indexed once into
a single `.bsindex` file:

```
java -jar bytesearch-<version>-all.jar index --classpath "path/to/jars/**" [--platform path/to/platform/jars] \
  [--metadata metadata.json] [--previous deps.bsindex] --out deps.bsindex [--info-out deps.json]
java -jar bytesearch-<version>-all.jar index-info deps.bsindex [--json]
java -jar bytesearch-<version>-all.jar check-linkage-errors --index deps.bsindex --new build/libs/my-artifact.jar
```

- The index holds everything the checks need from the classpath, including Mixin data, so `--mixins` works with any
  index. `--old` and `--new` are always read from jars. Without `--old`, the indexed version of the changed artifact
  is the baseline.
- `--metadata` is applied when indexing; reports then take the classpath label, version and missing artifacts from the
  index. A `--metadata` given to `check-linkage-errors` applies to its `--classpath` jars only.
- `--previous`: an incremental build. Jars whose sha256 is unchanged are taken from the previous index instead of being
  parsed again. That needs the same ByteSearch version (and the same `reflectionApis` from `--config`); otherwise the
  index is rebuilt in full, with a warning. `--previous` and `--out` may be the same file.
- `--info-out` writes a small JSON (`formatVersion`, `toolVersion`, `sha256`, `label`, `version`, `created`,
  `artifacts`, `missing`) for workflows that publish and download index files. `index-info --json` prints the same.
- An index file can only be read by a ByteSearch version with the same index format. Otherwise ByteSearch exits with
  code 2 and names the version that wrote the file, so CI should run the `toolVersion` from the info JSON.
- `reflectionApis` facts for the reflection heuristics (M6) will be stored at index time: config files given later to
  `check-linkage-errors` can only use facts the index has.

Measured on 248 jars from a Gradle cache (1.3 GB, 328,802 classes): the index is 135.5 MB and takes 6 s to build
(4 s incremental with no change), and loading it takes 0.9 s instead of 3.6 s for parsing the jars.

## CI

[`examples/github-actions/check-linkage-errors.yml`](examples/github-actions/check-linkage-errors.yml) is a generic
GitHub Actions workflow: it builds the pull request and its base branch, downloads a published index file and the
ByteSearch version that wrote it, runs the check and writes the markdown report to the job summary.
