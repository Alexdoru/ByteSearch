# ByteSearch

ByteSearch is a static bytecode analysis CLI tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

Status: milestone M3. `check-linkage-errors` reports what a change to one artifact breaks in the others:
- references (calls, field accesses, type uses, method handles, invokedynamic and ConstantDynamic),
- class hierarchies (final classes and methods, new abstract methods, overrides that stopped overriding),
- references from the changed artifact into older versions of its dependencies (outgoing check),
- optionally, Mixins into the changed artifact (`--mixins`).

It can also check a whole classpath (`--all`). Reports come as text, markdown or JSON, and a config file can ignore
findings or change their severity. A classpath can be indexed once into an index file, so CI runs read one file
instead of hundreds of jars. `search` and the reflection heuristics come in later milestones.

## Commands

| Command | Description |
|---|---|
| [`check-linkage-errors`](#check-linkage-errors) | Reports references from other artifacts that a change to one artifact newly breaks, or with `--all`, everything already broken on a classpath. |
| [`index`](#index) | Indexes a classpath and platform classes into one `.bsindex` file for `check-linkage-errors --index`. |
| [`index-info`](#index-info) | Prints an index file's header and artifacts, with versions and sizes. |

Commands are run as `java -jar bytesearch-<version>-all.jar <command> [options]`. Every command also takes
`-h`/`--help` and `-V`/`--version`.

## Command reference

### check-linkage-errors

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

| Option | Argument | Default | Description |
|---|---|---|---|
| `--new` | `<jar\|dir>...` | | The changed artifact as built by the change. The classpath artifact it replaces is found by shared class names (or named with `--target`) and removed from the classpath. Required unless `--all` is given. |
| `--old` | `<jar\|dir>...` | target artifact on the classpath | The same artifact before the change. |
| `--all` | | | Check the whole classpath instead of a change (see [Whole classpath](#whole-classpath)). Excludes `--new`, `--old` and `--target`. |
| `--classpath`, `-cp` | `<jar\|dir>...` | | The other artifacts. A directory is scanned non-recursively, `dir/**` recursively. Jars nested in jars are checked too. With `--index`, these jars replace the index artifacts with the same name. |
| `--index` | `<file>` | | An index file (see [`index`](#index)) instead of, or together with, `--classpath`. |
| `--platform` | `<jar\|dir>...` | | Classes the runtime provides that aren't on the classpath. Without them, references that reach such classes can only be reported as warnings. |
| `--target` | `<name>` | auto-detected | Artifact name of the changed artifact on the classpath. Repeatable. |
| `--metadata` | `<file>` | | Metadata file for the `--classpath` jars. |
| `--config` | `<file>...` | | Config files (`bytesearch.json`), merged in order (see [Config file](#config-file)). |
| `--jdk8-rt` | `<rt.jar>` | | A Java 8 `rt.jar`, consulted after the running JVM's classes. |
| `--ignore-package` | `<prefix>` | | Package prefix whose classes are not checked as consumers (e.g. shaded libraries). Repeatable. |
| `--mixins` | | off | Also check Mixins (SpongePowered Mixin, MixinExtras) that target the changed artifact, and the changed artifact's own mixins into others. |
| `--no-outgoing` | | | Skip the check of references from the changed artifact into other artifacts. |
| `--show-preexisting` | | off | Also list problems that already existed with the old version (counted either way). |
| `--show-unknown` | | off | With `--all`, also list references that couldn't be decided. |
| `--format` | `text\|markdown\|json` | `text` | Output format. `--format`/`--output` pairs may be repeated to write several reports, e.g. `--format markdown --output report.md --format json --output report.json`. |
| `--output` | `<file>` | standard output | File for the preceding `--format`. |
| `--markdown-limit` | `<chars>` | `60000` | Maximum size of markdown reports (the default fits a GitHub comment). |
| `--fail-on` | `error\|warning\|never` | `error` | Lowest severity that makes the exit code 1. |
| `--verbose` | | off | Print timings and packages defined by several artifacts. |

Exit codes: `0` no failing findings, `1` failing findings, `2` usage or internal error.

#### Whole classpath

```
java -jar bytesearch-<version>-all.jar check-linkage-errors --all --classpath "path/to/jars/**" [--mixins] [--show-unknown]
```

lists everything that's already broken in a set of jars. References that can't be decided (for example into classes
that aren't on the classpath) are counted as unknown, and listed with `--show-unknown`.

#### Config file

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

#### Self-consistency check

Running with the same jar as `--old` and `--new` over a real classpath must report zero errors:

```
java -jar bytesearch-<version>-all.jar check-linkage-errors -cp path/to/jars \
  --new path/to/jars/some-artifact.jar --old path/to/jars/some-artifact.jar --mixins
```

### index

Parsing a few hundred jars in every CI run is slow, so a classpath (and its platform classes) can be indexed once into
a single `.bsindex` file:

```
java -jar bytesearch-<version>-all.jar index --classpath "path/to/jars/**" [--platform path/to/platform/jars] \
  [--metadata metadata.json] --out deps.bsindex [--info-out deps.json]
java -jar bytesearch-<version>-all.jar check-linkage-errors --index deps.bsindex --new build/libs/my-artifact.jar
```

| Option | Argument | Default | Description |
|---|---|---|---|
| `--classpath`, `-cp` | `<jar\|dir>...` | | Required. The jars to index. A directory is scanned non-recursively, `dir/**` recursively. |
| `--platform` | `<jar\|dir>...` | | Classes the runtime provides that aren't part of the classpath. |
| `--metadata` | `<file>` | | Metadata file for the `--classpath` jars. |
| `--config` | `<file>...` | | Config files whose `reflectionApis` are extracted into the index. |
| `--out` | `<file>` | | Required. The index file to write. |
| `--info-out` | `<file>` | | Also write the index file's info JSON. |
| `--verbose` | | off | Print timings. |

- The index is always built from scratch from the given jars.
- The index holds everything the checks need from the classpath, including Mixin data, so `--mixins` works with any
  index. `--old` and `--new` are always read from jars. Without `--old`, the indexed version of the changed artifact
  is the baseline.
- `--metadata` is applied when indexing; reports then take the classpath label, version and missing artifacts from the
  index. A `--metadata` given to `check-linkage-errors` applies to its `--classpath` jars only.
- `--info-out` writes a small JSON (`formatVersion`, `toolVersion`, `sha256`, `label`, `version`, `created`,
  `artifacts`, `missing`) for workflows that publish and download index files. `index-info --json` prints the same.
- An index file can only be read by a ByteSearch version with the same index format. Otherwise ByteSearch exits with
  code 2 and names the version that wrote the file, so CI should run the `toolVersion` from the info JSON.
- `reflectionApis` facts for the reflection heuristics (M7) will be stored at index time: config files given later to
  `check-linkage-errors` can only use facts the index has.

Measured on 248 jars from a Gradle cache (1.3 GB, 328,802 classes): the index is 135.5 MB and takes 6 s to build, and
loading it takes 0.9 s instead of 3.6 s for parsing the jars.

### index-info

```
java -jar bytesearch-<version>-all.jar index-info deps.bsindex [--json]
```

| Option | Argument | Default | Description |
|---|---|---|---|
| `<index file>` | | | Required. The index file to describe. |
| `--json` | | off | Print the info JSON (as written by `index --info-out`) instead. |

Without `--json`, it prints the index format version, the ByteSearch version that wrote the file and when, the
classpath label and version, the missing artifacts, and one line per artifact with its role (classpath or platform),
class count, size and origin.

## CI

[`examples/github-actions/check-linkage-errors.yml`](examples/github-actions/check-linkage-errors.yml) is a generic
GitHub Actions workflow: it builds the pull request and its base branch, downloads a published index file and the
ByteSearch version that wrote it, runs the check and writes the markdown report to the job summary.
