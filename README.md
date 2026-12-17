# ByteSearch

ByteSearch is a static bytecode analysis CLI tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

Status: milestone M5. `check-linkage` reports what a change to one artifact breaks in the others:
- references (calls, field accesses, type uses, method handles, invokedynamic and ConstantDynamic),
- class hierarchies (final classes and methods, new abstract methods, overrides that stopped overriding),
- references from the changed artifact into older versions of its dependencies (outgoing check),
- optionally, Mixins into the changed artifact (`--mixins`),
- optionally, reflective lookups with constant arguments (`--reflection`),
- optionally, annotation uses against the annotation types, enums and classes they name (`--annotations`).

It can also check a whole classpath (`--all`). Reports come as text, markdown or JSON, and a config file can ignore
findings or change their severity. A classpath can be indexed once into an index file, so CI runs read one file
instead of hundreds of jars. `search` comes in a later milestone.

## Commands

| Command | Description |
|---|---|
| [`check-linkage`](#check-linkage) | Reports references from other artifacts that a change to one artifact newly breaks, or with `--all`, everything already broken on a classpath. |
| [`index`](#index) | Indexes a classpath and platform classes into one `.bsindex` file for `check-linkage --index`. |
| [`index-info`](#index-info) | Prints an index file's header and artifacts, with versions and sizes. |

Commands are run as `java -jar bytesearch-<version>-all.jar <command> [options]`. Every command also takes
`-h`/`--help` and `-V`/`--version`.

## Command reference

### check-linkage

```
java -jar bytesearch-<version>-all.jar check-linkage \
  (--classpath path/to/other/jars | --index deps.bsindex) \
  --new build/libs/my-artifact.jar \
  [--old base/build/libs/my-artifact.jar] \
  [--platform path/to/platform/jars] \
  [--metadata metadata.json] [--config bytesearch.json] \
  [--mixins] [--reflection] [--annotations] \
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
| `--reflection` | | off | Also check reflective lookups (`Class.forName`, `getDeclaredField`, `MethodHandles.Lookup.findVirtual`, ... and the helpers in `reflectionApis`) whose class and names are constants. Other strings are not checked, even if they look like class names. A removed class, field or method they look up is an ERROR (`REFLECTION_CLASS_MISSING`, `REFLECTION_FIELD_MISSING`, `REFLECTION_METHOD_MISSING`). |
| `--annotations` | | off | Also check annotation uses (on classes, fields, methods and parameters, nested ones included) against the annotation types, enums and classes they name. Reading the annotation would throw for a value of the wrong type, a required element that isn't set, or a removed enum constant or class: these are ERRORs (`ANNOTATION_ELEMENT_TYPE_MISMATCH`, `ANNOTATION_ELEMENT_REQUIRED`, `ANNOTATION_ENUM_CONSTANT_MISSING`, `ANNOTATION_CLASS_VALUE_MISSING`). Changes that make reflection silently miss an annotation or a value are WARNINGs (`ANNOTATION_TYPE_MISSING`, `ANNOTATION_TYPE_CHANGED`, `ANNOTATION_RETENTION_CHANGED`, `ANNOTATION_ELEMENT_MISSING`). |
| `--no-outgoing` | | | Skip the check of references from the changed artifact into other artifacts. |
| `--show-preexisting` | | off | Also list problems that already existed with the old version (counted either way). |
| `--show-unknown` | | off | With `--all`, also list references that couldn't be decided. |
| `--show-ignored` | | off | Also list findings ignored by the config file in text and markdown reports (counted either way; always in JSON). |
| `--show-duplicate` | | off | Print packages defined by several artifacts. |
| `--format` | `text\|markdown\|json` | `text` | Output format. `--format`/`--output` pairs may be repeated to write several reports, e.g. `--format markdown --output report.md --format json --output report.json`. |
| `--output` | `<file>` | standard output | File for the preceding `--format`. |
| `--markdown-limit` | `<chars>` | `60000` | Maximum size of markdown reports (the default fits a GitHub comment). |
| `--fail-on` | `error\|warning\|never` | `error` | Lowest severity that makes the exit code 1. |

Timings per phase are always printed to standard error.

Exit codes: `0` no failing findings, `1` failing findings, `2` usage or internal error.

#### Whole classpath

```
java -jar bytesearch-<version>-all.jar check-linkage --all --classpath "path/to/jars/**" [--mixins] [--reflection] [--annotations] [--show-unknown]
```

lists everything that's already broken in a set of jars. References that can't be decided (for example into classes
that aren't on the classpath) are counted as unknown, and listed with `--show-unknown`.

#### Config file

A config file (conventionally `bytesearch.json`, e.g. at the root of the repository being checked) tunes what
`check-linkage` reports without changing the command line. It's used to:

- **acknowledge known problems** (`ignore`), so a breakage you already know about and accept doesn't fail every run,
- **change how serious a kind of finding is** (`severity`), e.g. to make `OVERRIDE_LOST` informational in a project
  where it's usually intentional,
- **skip library code embedded in other jars** (`ignorePackages`), e.g. shaded copies of Guava whose references
  aren't yours to fix,
- **declare reflection helpers** (`reflectionApis`) for `--reflection`.

```json
{
  "ignore": [
    { "code": "MISSING_METHOD", "consumerArtifact": "SomeArtifact", "target": "com/example/Foo#bar*", "reason": "fix pending, see #123" },
    { "target": "com/example/internal/**", "reason": "internal API, consumers were warned" }
  ],
  "severity": { "OVERRIDE_LOST": "INFO", "PLATFORM_UNKNOWN": "ERROR" },
  "ignorePackages": ["shadow/", "com/google/"],
  "reflectionApis": [
    { "owner": "com/example/ReflectUtil", "name": "findField", "kind": "field", "declared": true, "classArg": 0, "nameArgs": [1] }
  ]
}
```

Every key is optional.

**`ignore`**: a list of rules. A finding is ignored when it matches every field a rule gives (a missing field matches
anything):

| Field | Matches |
|---|---|
| `code` | The finding code, e.g. `MISSING_METHOD` (case-insensitive; the codes are the ones shown in reports). |
| `consumerArtifact` | The exact name of the artifact that holds the broken code: its name from the metadata file, otherwise the jar file name without extension. |
| `target` | The finding's target (the class or member shown after the code in reports), as a pattern: `owner`, `owner#member` or `owner#member(desc)`. The owner is an internal or dotted class name in which `*` matches within one package and `**` across packages; `*` in the member or descriptor matches anything. A pattern without `#member` matches the class and all its members. Examples: `com/example/Foo`, `com.example.api.**`, `com/example/Foo#get*`, `com/example/Foo#bar(I)V`. |
| `reason` | Not matched: shown next to the ignored finding in reports. |

Ignored findings aren't hidden: reports list them in a separate "ignored by configuration" section with their reason,
and count them separately. They never affect the exit code.

**`severity`**: maps a finding code to `ERROR`, `WARNING` or `INFO`. It applies to every finding with that code,
except pre-existing ones, and is applied before `ignore`. Combined with `--fail-on`, it decides which findings fail the
run: lowering a code to `INFO` keeps it in the report without failing the default `--fail-on error`, and raising one to
`ERROR` makes it fail.

**`ignorePackages`**: class-name prefixes (internal or dotted) whose classes aren't checked as consumers: references
*from* them are not reported. It adds to `--ignore-package`. The match is a plain string prefix, so end a package with
`/` (`com/google/`, not `com/google`) to avoid also matching `com/googlex/`.

**`reflectionApis`**: reflection helper methods checked by `--reflection`, added to the built-in JDK list. Argument
indexes don't count the receiver.

| Field | Meaning |
|---|---|
| `owner`, `name` | Required. The helper method (owner as an internal or dotted class name). |
| `desc` | Optional. Picks one overload, e.g. to skip an overload that takes an index instead of a name. |
| `kind` | Required. What the helper looks up: `class`, `field` or `method`. |
| `classArg` | The index of its `Class` argument. Required for `field` and `method`; not allowed for `class`. |
| `nameArgs` | Required. The indexes of its name arguments (member names, or class names for `class`); a `String[]` argument means "any of these names". |
| `declared` | Optional, `field` and `method` only. `true` if the helper only finds members the class declares itself (like `getDeclaredField`); otherwise supertypes are searched too. |
| `paramTypesArg` | Optional, `method` only. The index of a `Class[]` argument with the parameter types. |

A call is only checked when its class and names are constants in the calling method. When checking with `--index`,
pass these configs to the `index` command too: facts are extracted when indexing, and `check-linkage --reflection`
exits with code 2 if its config has `reflectionApis` the index wasn't built with.

**Several files**: `--config` takes several files (or may be repeated), merged in order: `ignore`, `ignorePackages`
and `reflectionApis` are concatenated, and for `severity` the later file wins. A typical setup passes an
ecosystem-wide config first, then the repository's own. An unreadable file, an unknown code or severity, or an invalid
pattern exits with code 2.

#### Self-consistency check

Running with the same jar as `--old` and `--new` over a real classpath must report zero errors:

```
java -jar bytesearch-<version>-all.jar check-linkage -cp path/to/jars \
  --new path/to/jars/some-artifact.jar --old path/to/jars/some-artifact.jar --mixins
```

### index

Parsing a few hundred jars in every CI run is slow, so a classpath (and its platform classes) can be indexed once into
a single `.bsindex` file:

```
java -jar bytesearch-<version>-all.jar index --classpath "path/to/jars/**" [--platform path/to/platform/jars] \
  [--metadata metadata.json] --out deps.bsindex [--info-out deps.json]
java -jar bytesearch-<version>-all.jar check-linkage --index deps.bsindex --new build/libs/my-artifact.jar
```

| Option | Argument | Default | Description |
|---|---|---|---|
| `--classpath`, `-cp` | `<jar\|dir>...` | | Required. The jars to index. A directory is scanned non-recursively, `dir/**` recursively. |
| `--platform` | `<jar\|dir>...` | | Classes the runtime provides that aren't part of the classpath. |
| `--metadata` | `<file>` | | Metadata file for the `--classpath` jars. |
| `--config` | `<file>...` | | Config files whose `reflectionApis` are extracted into the index. |
| `--out` | `<file>` | | Required. The index file to write. |
| `--info-out` | `<file>` | | Also write the index file's info JSON. |

- The index is always built from scratch from the given jars.
- The index holds everything the checks need from the classpath, including Mixin and annotation data, so `--mixins`
  and `--annotations` work with any index. `--old` and `--new` are always read from jars. Without `--old`, the indexed version of the changed artifact
  is the baseline.
- `--metadata` is applied when indexing; reports then take the classpath label, version and missing artifacts from the
  index. A `--metadata` given to `check-linkage` applies to its `--classpath` jars only.
- `--info-out` writes a small JSON (`formatVersion`, `toolVersion`, `sha256`, `label`, `version`, `created`,
  `artifacts`, `missing`) for workflows that publish and download index files. `index-info --json` prints the same.
- An index file can only be read by a ByteSearch version with the same index format. Otherwise ByteSearch exits with
  code 2 and names the version that wrote the file, so CI should run the `toolVersion` from the info JSON.
- The reflection facts of the built-in APIs and of the `reflectionApis` given to `index` are stored at index time;
  `check-linkage --reflection` exits with code 2 if its config adds `reflectionApis` the index doesn't have.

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

[`examples/github-actions/check-linkage.yml`](examples/github-actions/check-linkage.yml) is a generic
GitHub Actions workflow: it builds the pull request and its base branch, downloads a published index file and the
ByteSearch version that wrote it, runs the check and writes the markdown report to the job summary.
