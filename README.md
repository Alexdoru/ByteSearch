# ByteSearch

ByteSearch is a static bytecode analysis tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

Status: milestone M1. `check-linkage-errors` checks references (calls, field accesses, type uses, method handles,
invokedynamic and ConstantDynamic) from every other artifact against an old and a new version of one artifact,
with text and JSON output. Hierarchy, outgoing and Mixin checks, markdown output, the config file and index files
come in later milestones.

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
  [--metadata metadata.json] \
  [--format text|json [--output <file>]]...
```

- `--classpath` (`-cp`): files or directories; a directory is scanned non-recursively, `dir/**` recursively. Jars
  nested in jars are checked too.
- `--new`: the changed artifact. The classpath artifact it replaces is found by shared class names (or name it with
  `--target <name>`) and removed from the classpath.
- `--old`: the artifact before the change. Defaults to the version found on the classpath.
- `--platform`: classes the runtime provides that aren't on the classpath. Without them, references that reach such
  classes can only be reported as warnings.
- `--show-preexisting`: also list problems that already existed with the old version (counted either way).
- `--fail-on error|warning|never` (default `error`); `--ignore-package <prefix>`; `--jdk8-rt <rt.jar>`;
  `--verbose` prints timings and packages defined by several artifacts.

Exit codes: `0` no failing findings, `1` failing findings, `2` usage or internal error.

### Self-consistency check

Running with the same jar as `--old` and `--new` over a real classpath must report zero errors:

```
java -jar bytesearch-<version>-all.jar check-linkage-errors -cp path/to/jars \
  --new path/to/jars/some-artifact.jar --old path/to/jars/some-artifact.jar
```
