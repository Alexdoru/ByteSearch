# ByteSearch

ByteSearch is a static bytecode analysis CLI tool for the JVM. It loads a set of jars into one in-memory index and runs
analyses on it. See [SPEC.md](SPEC.md) for the full specification.

`check-linkage` reports what a change to one artifact breaks in the others:
- references (calls, field accesses, type uses, method handles, invokedynamic and ConstantDynamic),
- class hierarchies (final classes and methods, new abstract methods, overrides that stopped overriding),
- references from the changed artifact into older versions of its dependencies (outgoing check),
- optionally, Mixins into the changed artifact (`--mixins`),
- optionally, reflective lookups with constant arguments (`--reflection`),
- optionally, annotation uses against the annotation types, enums and classes they name (`--annotations`).

It can also check a whole classpath (`--all`). Reports come as text, markdown or JSON, and a config file can ignore
findings or change their severity. A classpath can be indexed once into an index file, so CI runs read one file
instead of hundreds of jars, and an index file can be updated with new releases of some of its artifacts without
rebuilding it.

## Contents

- [1. Commands](#1-commands)
- [2. Command reference](#2-command-reference)
  - [2.1. Command: `check-linkage`](#21-command-check-linkage)
    - [2.1.1. Whole classpath](#211-whole-classpath)
    - [2.1.2. Config file](#212-config-file)
    - [2.1.3. Self-consistency check](#213-self-consistency-check)
  - [2.2. Command: `index`](#22-command-index)
  - [2.3. Command: `update-index`](#23-command-update-index)
  - [2.4. Command: `index-info`](#24-command-index-info)
- [3. Finding codes](#3-finding-codes)
  - [3.1. References](#31-references)
  - [3.2. Class hierarchies](#32-class-hierarchies)
  - [3.3. Outgoing references](#33-outgoing-references)
  - [3.4. Mixins (`--mixins`)](#34-mixins---mixins)
  - [3.5. Reflection (`--reflection`)](#35-reflection---reflection)
  - [3.6. Annotations (`--annotations`)](#36-annotations---annotations)
- [4. CI](#4-ci)

## 1. Commands

| Command | Description |
|---|---|
| [`check-linkage`](#21-command-check-linkage) | Reports references from other artifacts that a change to one artifact newly breaks, or with `--all`, everything already broken on a classpath. |
| [`index`](#22-command-index) | Indexes a classpath and platform classes into one `.bsindex` file for `check-linkage --index`. |
| [`update-index`](#23-command-update-index) | Writes a new index file from an index file and jars that replace some of its classpath artifacts. |
| [`index-info`](#24-command-index-info) | Prints an index file's header and artifacts, with versions and sizes. |

Commands are run as `java -jar bytesearch-<version>-all.jar <command> [options]`. Every command also takes
`-h`/`--help` and `-V`/`--version`.

## 2. Command reference

### 2.1. Command: `check-linkage`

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

```
--new <jar|dir>...            the changed artifact as built by the change; required unless --all is given
--old <jar|dir>...            the same artifact before the change; default: the target artifact on the classpath
--all                         check the whole classpath instead of a change (see Whole classpath);
                              excludes --new, --old and --target
--classpath, -cp <jar|dir>... the other artifacts; a directory is scanned non-recursively, dir/** recursively
--index <file>                an index file (see index) instead of, or together with, --classpath
--platform <jar|dir>...       classes the runtime provides that aren't on the classpath
--target <name>               artifact name of the changed artifact on the classpath; repeatable;
                              auto-detected if omitted
--metadata <file>             metadata file for the --classpath jars
--config <file>...            config files (bytesearch.json), merged in order (see Config file)
--jdk8-rt <rt.jar>            a Java 8 rt.jar, consulted after the running JVM's classes
--ignore-package <prefix>     package prefix whose classes are not checked as consumers (e.g. shaded
                              libraries); repeatable
--mixins                      also check Mixins into and out of the changed artifact; off by default
--reflection                  also check reflective lookups whose class and names are constants; off by default
--annotations                 also check annotation uses; off by default
--no-outgoing                 skip the check of references from the changed artifact into other artifacts
--show-preexisting            also list problems that already existed with the old version
--show-unknown                with --all, also list references that couldn't be decided
--show-ignored                also list findings ignored by the config file in text and markdown reports
--show-duplicate              print packages defined by several artifacts
--format text|markdown|json   output format, default text (repeatable with --output <file> per format)
--output <file>               file for the preceding --format, default standard output
--markdown-limit <chars>      maximum size of markdown reports, default 60000 (fits a GitHub comment)
--fail-on error|warning|never lowest severity that makes the exit code 1, default error
--no-log                      don't print the progress (index file summary, parsed jars, timings); warnings go to stderr
```

- The classpath artifact that `--new` replaces is found by shared class names (or named with `--target`) and removed
  from the classpath.
- Jars nested in jars are checked too. With both `--index` and `--classpath`, a jar replaces the index artifacts with
  the same name. See [Whole classpath](#211-whole-classpath), [Config file](#212-config-file) and
  [`index`](#22-command-index).
- Without `--platform`, references that reach classes the runtime provides can only be reported as warnings.
- `--mixins` checks the Mixins (SpongePowered Mixin, MixinExtras) that target the changed artifact, and the changed
  artifact's own mixins into others.
- `--reflection` checks `Class.forName`, `getDeclaredField`, `MethodHandles.Lookup.findVirtual`, ... and the helpers
  in `reflectionApis`. Other strings are not checked, even if they look like class names. A removed class, field or
  method they look up is an ERROR (`REFLECTION_CLASS_MISSING`, `REFLECTION_FIELD_MISSING`,
  `REFLECTION_METHOD_MISSING`).
- `--annotations` checks annotation uses (on classes, fields, methods and parameters, nested ones included) against
  the annotation types, enums and classes they name. Reading the annotation would throw for a value of the wrong
  type, a required element that isn't set, or a removed enum constant or class: these are ERRORs
  (`ANNOTATION_ELEMENT_TYPE_MISMATCH`, `ANNOTATION_ELEMENT_REQUIRED`, `ANNOTATION_ENUM_CONSTANT_MISSING`,
  `ANNOTATION_CLASS_VALUE_MISSING`). Changes that make reflection silently miss an annotation or a value are WARNINGs
  (`ANNOTATION_TYPE_MISSING`, `ANNOTATION_TYPE_CHANGED`, `ANNOTATION_RETENTION_CHANGED`, `ANNOTATION_ELEMENT_MISSING`).
- Pre-existing, unknown and ignored findings are counted either way; ignored findings are always listed in JSON.
- To write several reports, repeat `--format`/`--output` pairs, e.g.
  `--format markdown --output report.md --format json --output report.json`.

Timings per phase are always printed to standard error.

Exit codes: `0` no failing findings, `1` failing findings, `2` usage or internal error.

#### 2.1.1. Whole classpath

```
java -jar bytesearch-<version>-all.jar check-linkage --all --classpath "path/to/jars/**" [--mixins] [--reflection] [--annotations] [--show-unknown]
```

lists everything that's already broken in a set of jars. References that can't be decided (for example into classes
that aren't on the classpath) are counted as unknown, and listed with `--show-unknown`.

#### 2.1.2. Config file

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

#### 2.1.3. Self-consistency check

Running with the same jar as `--old` and `--new` over a real classpath must report zero errors:

```
java -jar bytesearch-<version>-all.jar check-linkage -cp path/to/jars \
  --new path/to/jars/some-artifact.jar --old path/to/jars/some-artifact.jar --mixins
```

### 2.2. Command: `index`

Parsing a few hundred jars in every CI run is slow, so a classpath (and its platform classes) can be indexed once into
a single `.bsindex` file:

```
java -jar bytesearch-<version>-all.jar index --classpath "path/to/jars/**" [--platform path/to/platform/jars] \
  [--metadata metadata.json] --out deps.bsindex [--info-out deps.json]
java -jar bytesearch-<version>-all.jar check-linkage --index deps.bsindex --new build/libs/my-artifact.jar
```

```
--classpath, -cp <jar|dir>... the jars to index; required; a directory is scanned non-recursively, dir/** recursively
--platform <jar|dir>...       classes the runtime provides that aren't part of the classpath
--metadata <file>             metadata file for the --classpath jars
--config <file>...            config files whose reflectionApis are extracted into the index
--out <file>                  the index file to write; required
--info-out <file>             also write the index file's info JSON
--no-log                      don't print the progress (timings, index file summary); warnings go to stderr
```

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

### 2.3. Command: `update-index`

When one artifact of an indexed classpath has a new release, the index file can be updated with just that jar,
without the other jars or the platform classes:

```
java -jar bytesearch-<version>-all.jar update-index --index deps.bsindex --new path/to/new-release.jar \
  [--metadata metadata.json] [--out new.bsindex] [--info-out deps.json]
```

```
--index <file>                the index file to update; required
--new <jar|dir>...            jars that replace the classpath artifacts with the same name; required
--metadata <file>             metadata file for the jars
--out <file>                  the index file to write; default: replace the --index file
--info-out <file>             also write the new index file's info JSON
--no-log                      don't print the progress (replaced artifacts, timings, index file summary)
```

- Each jar replaces the classpath artifacts with the same name (and the jars nested in them), in their place in the
  lookup order. Every other artifact is copied as it was indexed. The result is the same as building the index from
  scratch with the new jar.
- Nothing is ever added: a jar whose name matches no classpath artifact, a jar named like a platform artifact, and two
  jars with the same name exit with code 2. A jar without a metadata entry is named after its file, which usually isn't
  the name in the index, so pass `--metadata`. Its entries for artifacts kept from the index are not reported as
  unmatched, so the metadata file of the whole classpath can be passed with a single jar.
- The classpath label, version and missing artifacts come from `--metadata` when it has them, otherwise from the index
  file.
- The jars are parsed with the `reflectionApis` the index was built with.
- The new file is written to a temporary file first and then moved into place, so without `--out` the `--index` file
  is replaced atomically.
- Only index files written by the same ByteSearch version can be updated; others exit with code 2. `--classpath`,
  `--platform` and `--config` exit with code 2 too: changing the platform classes or the reflection APIs needs a full
  build with `index`.

### 2.4. Command: `index-info`

```
java -jar bytesearch-<version>-all.jar index-info deps.bsindex [--json]
```

```
<index file>                  the index file to describe; required
--json                        print the info JSON (as written by index --info-out) instead; off by default
```

Without `--json`, it prints the index format version, the ByteSearch version that wrote the file and when, the
classpath label and version, the missing artifacts, and one line per artifact with its role (classpath or platform),
class count, size and origin.

## 3. Finding codes

Every finding has a code and a severity:
- **ERROR**: the code fails at runtime; the report names the error it throws. Makes the exit code 1 by default.
- **WARNING**: probably a problem, but nothing fails for certain. Makes the exit code 1 only with `--fail-on warning`.
- **INFO**: for information only. Never affects the exit code.

The severities below are the defaults; the config file's `severity` changes them per code (see
[Config file](#212-config-file)). When checking a change, only problems that are new with the new version are reported;
problems that already existed are listed as INFO with `--show-preexisting`. With `--all`, every problem on the classpath
is reported.

### 3.1. References

Every reference in the other artifacts: calls, field accesses, type uses, method handles, invokedynamic and
ConstantDynamic.

| Code | Severity | Reported when |
|---|---|---|
| `MISSING_CLASS` | ERROR | A referenced class, or a class needed to resolve the reference (such as a superclass), doesn't exist. |
| `MISSING_METHOD` | ERROR | A called method doesn't exist with that name and descriptor. |
| `MISSING_FIELD` | ERROR | An accessed field doesn't exist with that name and type. |
| `STATIC_MISMATCH` | ERROR | A method or field is static but accessed as an instance member, or the other way around. |
| `ITF_MISMATCH` | ERROR | A member is referenced as a class member but its owner is an interface, or the other way around. |
| `ILLEGAL_ACCESS` | ERROR | A class or member isn't accessible from the referring class (e.g. it became private or package-private). |
| `FINAL_FIELD_WRITE` | ERROR | A final field is written from another class. |
| `FIELD_SHADOW_GAINED` | WARNING | An accessed field is now hidden by another field with the same name and type, added to a class or interface that is searched first. The code still links, but uses the other field. Not reported with `--all`. |
| `FIELD_SHADOW_LOST` | WARNING | An accessed field was removed or changed its type, and the reference now resolves to a field with the same name and type that it used to hide. The code still links, but uses the other field. Not reported with `--all`. |
| `ABSTRACT_INSTANTIATION` | ERROR | A class instantiated with `new` is abstract or an interface. |
| `CLASS_INTERFACE_MISMATCH` | ERROR | A superclass is an interface, or an implemented interface is a class. |
| `LAMBDA_INTERFACE_MISMATCH` | ERROR | A functional interface implemented by a lambda or method reference no longer has the method the lambda implements, has a new abstract method, or is no longer an interface. |
| `PLATFORM_UNKNOWN` | WARNING | A member is no longer found in the changed artifact, and the lookup reached a class that isn't on the classpath or platform, so the member may still exist there. `--platform` turns this into a definite answer. With `--all`, references that can't be decided are INFO findings, listed with `--show-unknown`. |

### 3.2. Class hierarchies

Classes in the other artifacts that extend or implement classes of the changed artifact.

| Code | Severity | Reported when |
|---|---|---|
| `FINAL_CLASS_EXTENDED` | ERROR | A class extends a final class. |
| `FINAL_METHOD_OVERRIDDEN` | ERROR | A method overrides a final method. |
| `ABSTRACT_NOT_IMPLEMENTED` | ERROR | A concrete class doesn't implement an abstract method it inherits (an abstract class method, or an interface method without a default). |
| `DEFAULT_METHOD_CONFLICT` | ERROR | A concrete class inherits the same default method from several unrelated interfaces and doesn't override it. |
| `OVERRIDE_LOST` | WARNING | A method no longer overrides the method it overrode with the old version, because that method changed its descriptor or was removed. Not reported with `--all`. |
| `OVERRIDE_GAINED` | WARNING | A method that overrode nothing with the old version now overrides a method of the changed artifact, because that method was added or became overridable (e.g. package-private to public). Calls to it may now run the other artifact's code. Not reported with `--all`. |

### 3.3. Outgoing references

References from the changed artifact into the other artifacts.

| Code | Severity | Reported when |
|---|---|---|
| `OUTGOING_UNRESOLVED` | ERROR | A reference from the changed artifact into another classpath artifact doesn't resolve, e.g. because the change was compiled against a newer version of a dependency. The message starts with the underlying code (e.g. `MISSING_METHOD:`). With `--mixins`, this also covers the changed artifact's own mixins into other artifacts. With `--all`, these are reported with the reference codes instead. |

### 3.4. Mixins (`--mixins`)

Mixins in the other artifacts that target the changed artifact.

| Code | Severity | Reported when |
|---|---|---|
| `MIXIN_TARGET_CLASS_NOT_FOUND` | ERROR, WARNING for `@Pseudo` mixins | A mixin's target class doesn't exist. |
| `MIXIN_SHADOW_TARGET_NOT_FOUND` | ERROR | A `@Shadow` field or method isn't in the target class or its supertypes. |
| `MIXIN_OVERWRITE_TARGET_NOT_FOUND` | ERROR | An `@Overwrite` method isn't in the target class. |
| `MIXIN_ACCESSOR_TARGET_NOT_FOUND` | ERROR | The field or method of an `@Accessor` or `@Invoker` is missing or has an incompatible type. |
| `MIXIN_TARGET_METHOD_NOT_FOUND` | ERROR, WARNING with `require = 0` | The method selectors of an injector (`@Inject`, `@Redirect`, `@WrapOperation`, ...) match no method in the target class. |
| `MIXIN_AT_TARGET_NOT_FOUND` | ERROR, WARNING with `require = 0` | An injector's `@At` (`INVOKE`, `INVOKE_ASSIGN`, `INVOKE_STRING`, `FIELD` or `NEW`) matches no instruction in the target method, taking `opcode` and `ordinal` into account. |
| `MIXIN_DEFINITION_TARGET_NOT_FOUND` | ERROR, WARNING with `require = 0` | None of the methods, fields and types a MixinExtras `@Definition` id stands for is used in the target method. The `@Expression` itself isn't checked. |
| `MIXIN_SELECTOR_INVALID` | INFO | A selector can't be parsed. Always reported, even when it isn't new. |

Members annotated `@Dynamic` get none of the `..._NOT_FOUND` findings except `MIXIN_TARGET_CLASS_NOT_FOUND`.

### 3.5. Reflection (`--reflection`)

Reflective lookups in the other artifacts whose class and names are constants.

| Code | Severity | Reported when |
|---|---|---|
| `REFLECTION_CLASS_MISSING` | ERROR | A class lookup (`Class.forName`, ...) names a class that doesn't exist (with several names, none of them exists). |
| `REFLECTION_FIELD_MISSING` | ERROR | A field lookup (`getField`, `getDeclaredField`, `Lookup.findGetter`, ...) names a field that doesn't exist in its class. |
| `REFLECTION_METHOD_MISSING` | ERROR | A method or constructor lookup (`getMethod`, `getDeclaredConstructor`, `Lookup.findVirtual`, ...) names one that doesn't exist in its class. |

### 3.6. Annotations (`--annotations`)

Annotation uses in the other artifacts, against the annotation types, enums and classes they name.

| Code | Severity | Reported when |
|---|---|---|
| `ANNOTATION_TYPE_MISSING` | WARNING | The annotation type doesn't exist. Reflection silently ignores the annotation. |
| `ANNOTATION_TYPE_CHANGED` | WARNING | The type is no longer an annotation interface. Reflection silently ignores the annotation. |
| `ANNOTATION_RETENTION_CHANGED` | WARNING | The type's retention went from `RUNTIME` to `CLASS` or `SOURCE`, so reflection no longer sees the annotation. Not reported with `--all`. |
| `ANNOTATION_ELEMENT_MISSING` | WARNING | The use sets an element the annotation type no longer has. Its value is silently dropped. |
| `ANNOTATION_ELEMENT_TYPE_MISMATCH` | ERROR | The stored value doesn't match the element's type. |
| `ANNOTATION_ELEMENT_REQUIRED` | ERROR | The use doesn't set an element that has no default. |
| `ANNOTATION_ENUM_CONSTANT_MISSING` | ERROR | An enum value names an enum constant that doesn't exist. |
| `ANNOTATION_CLASS_VALUE_MISSING` | ERROR | A `Class` value names a class that doesn't exist. |

## 4. CI

[`examples/github-actions/check-linkage.yml`](examples/github-actions/check-linkage.yml) is a generic
GitHub Actions workflow: it builds the pull request and its base branch, downloads a published index file and the
ByteSearch version that wrote it, runs the check and writes the markdown report to the job summary.
