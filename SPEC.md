# ByteSearch — Specification

ByteSearch is a static bytecode analysis tool for the JVM. It loads a set of jars (a **classpath**) into one in-memory index of classes, members, references and (optionally) Mixin metadata, and runs analyses on that index.

It's built for ecosystems where many independently released **artifacts** (jars) run together and call into each other without stable APIs: plugin systems, modpacks, large multi-repo applications. Nothing in the tool is specific to one ecosystem. Its first user is the GT New Horizons Minecraft modpack, whose integration is described separately in **Part B**.

The first and most important analysis is **`check-linkage`**: a CI gate that tells a pull request author, *before merge*, that their change to artifact X breaks artifact Y at runtime (`NoSuchMethodError`, `NoSuchFieldError`, `NoClassDefFoundError`, `IncompatibleClassChangeError`, `IllegalAccessError`, `AbstractMethodError`, Mixin apply failures, …).

The second is **`search`**: ad-hoc queries over the whole classpath's bytecode ("who calls this method?", "who mixes into this class?", "which artifacts subclass this?"). The architecture must make it easy to add more analyses and queries later.

This document has two parts:
- **Part A — ByteSearch:** the generic tool. Must not contain anything specific to Minecraft or GTNH.
- **Part B — GTNH integration:** how GT New Horizons uses the tool: background, Minecraft-specific inputs, scripts and CI workflows. Everything ecosystem-specific lives here, and in the `GTNewHorizons/ByteSearch-Index` repository (index builds), the mod repositories' `.github/workflows/` (PR workflow) and `integrations/gtnh/` (GTNH README).

---

# Part A — ByteSearch

## A1. Goals and non-goals

### Goals
1. Detect, from bytecode alone, **binary incompatibilities newly introduced** by a change to one artifact, against every other artifact on the classpath.
2. Report only breakage **caused by the change** (not pre-existing breakage) so the signal is trustworthy enough to block merges.
3. Optionally understand **Mixins** (SpongePowered Mixin, MixinExtras) that target the changed artifact, since they're a common form of coupling in ecosystems that use them.
4. Also check the reverse direction: references **from** the changed artifact **into** other artifacts that don't resolve against the versions actually on the classpath.
5. Produce reports that are readable in a PR comment and machine-readable (JSON).
6. Run in CI in **under ~2 minutes** and under **~4 GB heap** for a classpath of ~250 jars.
7. Provide a general **index + query** foundation so new searches/analyses can be added cheaply.
8. Let a classpath be indexed **once** into an **index file** that many CI runs reuse, instead of every run reading every jar (§A6).
9. **The tool never accesses the network.** Every input is a path to local files or directories. Downloading is the job of whatever runs the tool (CI workflows, or the user).
10. **Ecosystem-agnostic.** No built-in knowledge of any framework, game or file format beyond the JVM, jars, and one optional built-in: Mixin support (§A4.5). Ecosystem specifics come in through inputs: platform classes, the metadata file (§A3.2), and the config file (§A4.10).

### Non-goals (for now)
- Detecting behavioral/semantic changes (same signature, different behavior).
- Resources and data files (configs, assets, serialized data formats).
- Fully analysing bytecode transformers / agents (only the reflection checks of §A4.6).
- A Gradle plugin (possible later; the CLI must be usable from one).
- Proving reachability. A broken reference in code that never runs is still reported. That's intentional: when many artifacts integrate with each other, "never runs" is rarely provable.

---

## A2. Technology

- **Language:** Java. Build with **Gradle (Kotlin DSL)**, toolchain Java 21, produce bytecode runnable on **Java 17+**.
- **Bytecode:** **ASM 9.x** (latest), `asm`, `asm-tree`, `asm-util` as needed. Must parse class files from version 50 up to the newest ASM supports; a class that fails to parse is skipped with a warning (never crash the whole run).
- **CLI:** picocli.
- **JSON:** Gson.
- **Tests:** JUnit 5.
- **Distribution:** a single fat jar (`bytesearch-<version>-all.jar`, Shadow plugin) attached to GitHub releases, run as `java -jar bytesearch.jar <command> ...`.
- Keep runtime dependencies minimal. No HTTP client: the tool doesn't use the network.

### Suggested module / package layout
```
bytesearch/
  core/        jar loading, class model, artifacts, JVM resolution engine
  metadata/    metadata file (§A3.2) parsing
  mixin/       mixin metadata extraction + selector/target matching
  analysis/    check-linkage, usages, future analyses
  search/      query parsing + query implementations
  index/       index file reader/writer (§A6)
  report/      Finding model, text / markdown / json renderers
  cli/         picocli commands
```
A single Gradle project with packages is fine; split into subprojects only if it helps.

### Repository layout
```
src/...                     the tool
examples/github-actions/    a generic example workflow (§A10)
integrations/gtnh/          GTNH documentation (Part B); its scripts and workflows live in ByteSearch-Index, GTNH-Actions-Workflows, DreamAssemblerXXL and the mod repositories
```

---

## A3. Core: loading and the index

### A3.1 Inputs
- **Jar sets** are given as files and/or directories (`*.jar` and `*.zip` files containing classes). A directory is scanned non-recursively; a path ending in `/**` (e.g. `mods/**`) is scanned recursively.
- **Nested jars:** any `*.jar` entry stored inside a jar (Fabric/Forge jar-in-jar, Spring Boot `BOOT-INF/lib/`, shaded libraries kept as jars, …) is indexed as a separate artifact attributed to the outer one, with origin `outer.jar!/inner.jar`. No framework-specific manifest attributes are needed to detect them.
- **Platform classes (optional but strongly recommended):** classes the runtime provides that aren't part of the classpath being checked, e.g. a game and its mod loader, an application server, an IDE. Given with `--platform <jar|dir>...`, in the same naming the artifacts reference them with. See §A4.7 for what happens without them.
- **JDK classes:** resolved from the running JVM via the `jrt:/` file system (for `java/*`, `javax/*`, …), plus optionally a Java 8 `rt.jar` via `--jdk8-rt`.
- **Excluded classes:** ignore library packages that artifacts embed, configurable (`--ignore-package` or the config file), empty by default. Collect statistics instead of guessing.
  - `--ignore-package <prefix>` (repeatable, internal or dotted): classes in those packages stay in the World and resolvable, but are not checked as consumers.
  - With `--show-duplicate`, the tool prints the packages whose classes are defined in more than one artifact (with the artifacts), so users can choose what to ignore.
- **Multi-release jars:** only base entries are indexed; `META-INF/versions/**`, `module-info.class` and `package-info.class` are skipped.
- `--jdk8-rt` is consulted after the running JVM's `jrt:/` classes, to fill in classes removed from newer JDKs.

### A3.2 Artifacts and the metadata file
Each loaded jar is an **Artifact** with:
- `name`: from the metadata file if given, otherwise the jar file name without extension.
- `version`, `sourceUrlTemplate`, `attributes`: from the metadata file, empty otherwise.
- `path`, `sha256`, origin (outer/nested jar).

The **metadata file** (`--metadata <file>`, optional) is a ByteSearch-defined JSON format that attaches identity to jars. Ecosystems generate it from their own manifests with a small script (Part B does this for GTNH):
```json
{
  "label": "GTNH daily",
  "version": "2.10.0-nightly-2026-12-11",
  "artifacts": [
    {
      "file": "gregtech-5.09.55.72.jar",
      "name": "GT5-Unofficial",
      "version": "5.09.55.72",
      "sourceUrlTemplate": "https://github.com/GTNewHorizons/GT5-Unofficial/blob/5.09.55.72/src/main/java/{path}#L{line}",
      "attributes": { "side": "BOTH" }
    }
  ],
  "missing": [
    { "name": "SomePrivateMod", "version": "1.0.0", "reason": "private repository" }
  ]
}
```
- Jars are matched to entries by **file name**. Jars without an entry get default identity. Entries without a jar are reported as unmatched (warning), except, for `update-index` (§A6.4), entries whose `name` is an artifact kept from the index file.
- `label`/`version` describe the classpath as a whole and appear in report headers.
- `sourceUrlTemplate` placeholders: `{path}` (package path + source file name, e.g. `gregtech/api/Foo.java`), `{line}`, `{class}` (internal name). With no template, reports show no link.
- `attributes` is free-form string key/values. The tool only carries them into reports and JSON output; it never interprets them.
- `missing` lists artifacts that belong to the classpath but couldn't be provided, so reports can say what wasn't checked.

### A3.3 Model (minimum)
```
ClassInfo   name (internal), access, superName, interfaces[], artifact, sourceFile,
            nestHost / nestMembers, fields[], methods[], annotations (visible + invisible),
            isMixin + MixinInfo (see §A5)
FieldInfo   owner, name, desc, access
MethodInfo  owner, name, desc, access, annotations, references[] (lazy or compact)
Reference   kind, owner, name, desc, opcode, fromClass, fromMethod (name+desc), line
            kinds: METHOD_CALL (invokevirtual/special/static/interface; flag itf),
                   FIELD_ACCESS (get/put field/static),
                   TYPE (new, checkcast, instanceof, anewarray, multianewarray, ldc Type,
                         catch type, superclass, interface),
                   METHOD_HANDLE (method handles: from invokedynamic / ConstantDynamic, and
                                  ldc Handle; see §A3.3.1),
                   STRING_CONSTANT (ldc String; for search),
                   REFLECTION (a reflective lookup with constant arguments, §A4.6: lookup kind,
                               class, member names, API and member descriptor)
            every reference also records `via`: DIRECT | INVOKEDYNAMIC | CONSTANT_DYNAMIC | LDC,
            and for handles the handle tag (H_INVOKEVIRTUAL, H_GETFIELD, …)
```

#### A3.3.1 `invokedynamic` and ConstantDynamic (must be fully unpacked)
Lambdas, method references (`Foo::bar`, `Foo::new`), records, string concatenation and custom bootstraps all compile to `invokedynamic`. The members they point to **don't** appear as ordinary method/field instructions; they're hidden inside the bootstrap method and its arguments. A tool that only looks at `INVOKE*`/`*FIELD` instructions silently misses them. Every `invokedynamic` instruction and every `ldc` of a `ConstantDynamic` must therefore be unpacked **recursively**, and each piece produces references located at that instruction (class, method, line):

1. **The bootstrap method handle** itself (e.g. `LambdaMetafactory.metafactory`, `StringConcatFactory.makeConcatWithConstants`, `ObjectMethods.bootstrap`, or a **custom bootstrap method in another artifact**) → a method reference.
2. **Every bootstrap argument**, recursively:
   - `Handle` → a reference according to its tag: `H_GETFIELD`/`H_PUTFIELD` (instance field), `H_GETSTATIC`/`H_PUTSTATIC` (static field), `H_INVOKEVIRTUAL`, `H_INVOKESTATIC`, `H_INVOKESPECIAL`, `H_NEWINVOKESPECIAL` (constructor `<init>`), `H_INVOKEINTERFACE`. The tag and `Handle.isInterface()` give the expected static-ness and interface-ness, so the link-time checks of §A3.5 apply (e.g. a method reference to a method that changed from static to instance must be reported).
   - `Type` of sort METHOD (a `MethodType`) → TYPE references for every class in the descriptor. Unlike ordinary descriptors, these are resolved eagerly when the call site is linked, so they **are** linkage-relevant.
   - `Type` of sort OBJECT/ARRAY (a class constant) → TYPE reference.
   - `ConstantDynamic` → recurse into its bootstrap method and arguments; a class in its own field descriptor → TYPE reference.
   - `String` → STRING_CONSTANT (other primitive constants are ignored).
3. **The call site descriptor:** classes in an `invokedynamic`'s own descriptor are resolved when the call site is linked → TYPE references.
4. **Lambdas and method references** (bootstrap `LambdaMetafactory.metafactory` or `altMetafactory`): the functional interface is the return type of the call site descriptor, its method name is the `invokedynamic`'s name, and its erased signature is bootstrap argument 0. Also produce an **interface method reference** for that name + erased descriptor on the functional interface. If the target artifact renames or changes the abstract method of a functional interface that other artifacts implement with lambdas, the generated lambda class no longer implements it → `AbstractMethodError` at call time (code `LAMBDA_INTERFACE_MISMATCH`). For `altMetafactory`, also cover the extra marker interfaces and bridge method types in its arguments.
   The check: the generated class implements one method named like the call site for the SAM descriptor and each bridge descriptor. It's a mismatch if the SAM no longer resolves as an interface method, or if the functional interface or a marker interface has an abstract method (after default methods and public `Object` methods are taken into account) that isn't one of those.
5. **Runtime error reported:** a broken reference inside a call site fails when that call site is first executed, as `BootstrapMethodError` wrapping the underlying error. Set `expectedRuntimeError` accordingly (e.g. `java.lang.BootstrapMethodError: java.lang.NoSuchMethodError`), and say "via lambda / method reference" or "via invokedynamic bootstrap" in the message so authors can find the code.

These references are stored in the index file like any other (§A6.2), and `search --refs-to` returns them, marked with how they were reached.
Descriptor-only type mentions (parameter/return types) are **not** linkage-relevant on their own. Record them for `search`, but don't report them in `check-linkage` (the JVM resolves them lazily).

### A3.4 Worlds
A **World** is an ordered set of artifacts used for resolution: `platform` + `jdk` + the classpath. Class lookup by internal name returns the first definition in deterministic order. Duplicate definitions across artifacts must be recorded (exposed by `search --duplicates`). In `check-linkage`, a class defined in the target artifact wins over copies elsewhere. Exception: `java/**` classes always come from the JDK (the JVM refuses to define them in any other loader).

Indexing must be done **once per jar** and shared between the "old" and "new" worlds (they differ only in the target artifacts). Parallelize jar parsing.

Artifacts can come from two sources that must be interchangeable for every analysis: **jars parsed now**, or **artifacts loaded from an index file** (§A6). The analyses must not know or care which. Design the model so it can be fully serialized: an analysis may only use information that the index file stores.

### A3.5 Resolution engine
Implement JVM resolution (JVMS §5.4.3) over a World, memoized per `(world, owner, name, desc, kind)`:
- **Class resolution** (array types `[L...;` resolve to their element type; primitive arrays always OK).
- **Field resolution:** the class itself, then superinterfaces recursively, then the superclass chain.
- **Method resolution** (class refs): the class, then its superclass chain, then maximally-specific superinterface methods. **Interface method resolution:** the interface, then `java/lang/Object` public methods, then superinterfaces.
- **Signature-polymorphic methods** (`MethodHandle.invoke*`, `VarHandle.*`) always resolve.

The result is tri-state:
- `RESOLVED(member, declaringClass)`
- `FAILED(reason)`: definitively broken (all classes on the lookup path were known).
- `UNKNOWN(missingClass)`: the lookup reached a class that isn't in the World (e.g. a platform class when no platform jars were given, or a library that isn't on the classpath).

A class that isn't in the World is `FAILED` (MISSING_CLASS), not `UNKNOWN`, when its name is defined by the target artifact in OLD or NEW, or when its package contains classes of a classpath artifact: the artifact that owns a package is the authority on its classes, so a class it lacks is definitely missing. (Without the package rule, `--all` and the outgoing check could never report a missing class.) Any other missing class is `UNKNOWN`.

Access checks approximate the runtime package by the package name (class loaders aren't modelled).

On `RESOLVED`, also run the link-time checks that turn into runtime errors:
| Check | Runtime error |
|---|---|
| `invokestatic`/`getstatic`/`putstatic` on a non-static member, or the reverse | `IncompatibleClassChangeError` |
| `invokeinterface` on a class, or `invokevirtual`/`invokestatic` (non-itf) on an interface method ref with the wrong `itf` flag | `IncompatibleClassChangeError` |
| Access: private (respecting nestmates for class files ≥ 55), package-private across packages, protected (same package or subclass) | `IllegalAccessError` |
| `putfield`/`putstatic` on a `final` field from another class | `IllegalAccessError` |
| `new` on an abstract class or interface | `InstantiationError` |
| Type ref to a class that is now an interface where a class is required (superclass), or vice versa | `IncompatibleClassChangeError` |

---

## A4. Command: `check-linkage`

### A4.1 Purpose and CLI
```
bytesearch check-linkage
  --new <jar|dir>...            the changed artifact as built by the PR
  --old <jar|dir>...            the same artifact before the change (optional, see below)
  --all                         check the whole classpath instead of a change (§A4.8);
                                excludes --new/--old/--target
  --index <file>                index file (§A6): the normal CI input
  --classpath, -cp <jar|dir>... the other artifacts as jars (alternative to --index; one of the
                                two is required; both may be given, jars then override index
                                artifacts with the same name)
  --metadata <file>             metadata file (§A3.2) for jars given with --classpath
  --target <name>               artifact name of the changed artifact (used to exclude it from the
                                classpath and as the default --old); auto-detected if omitted
  --platform <jar|dir>...       platform classes (§A3.1)
  --config <file>...            bytesearch.json (§A4.10)
  --format text|markdown|json   (repeatable with --output <file> per format)
  --output <file>
  --show-preexisting            also list breakage that already existed with --old
  --show-unknown                with --all, also list references that couldn't be decided (§A4.8)
  --show-ignored                also list findings ignored by the config file (§A4.10) in text
                                and markdown reports
  --markdown-limit <chars>      size cap of markdown reports, default 60000 (§A4.9)
  --no-outgoing                 skip the outgoing check (§A4.4)
  --mixins                      also run the Mixin checks (§A4.5); off by default
  --reflection                  also run the reflection checks (§A4.6); off by default
  --annotations                 also run the annotation checks (§A4.11); off by default
  --fail-on error|warning|never  default error
  --no-log                      don't print the progress (§A8)
```
- `--new` is required unless `--all` is given.
- If `--old` is omitted, use the target artifact from `--classpath`/`--index` (an index stores every artifact's indexed version, so no extra input is needed).
- **Target auto-detection:** the classpath artifact that shares the most class names with `--new` (require ≥ 50% overlap, otherwise error and ask for `--target`). With several `--new` jars, detection runs for each. `--target` may be repeated.
- The target artifact(s) must always be removed from the classpath so old and new versions are never loaded together.
- `--old` and `--new` are always parsed from jars (they're small and come from the PR's own builds).
- With both `--index` and `--classpath`, a jar replaces the index artifacts with the same (top-level) name, at their place in the lookup order; `--platform` jars and the index's platform artifacts work the same way. `--metadata` applies to the `--classpath` jars only: reports take the classpath `label`/`version` from `--metadata` if it has them, otherwise from the index, and list the `missing` artifacts of both. The JSON report names the index file it used (`index`: file, formatVersion, toolVersion, created).
- Exit codes: `0` no failing findings, `1` failing findings, `2` usage/internal error (including an unreadable index file).

### A4.2 Core principle: diff the two worlds
Build `OLD = platform + jdk + (classpath − target) + old` and `NEW = platform + jdk + (classpath − target) + new`.

For **every reference in every consumer class** (all classpath classes outside the target), resolve it in both worlds, then classify:

| OLD | NEW | Result |
|---|---|---|
| RESOLVED | RESOLVED, checks pass | ok |
| RESOLVED | FAILED or link check fails | **ERROR**: newly broken |
| RESOLVED | UNKNOWN | **WARNING**: member no longer found in the artifact; may exist in a platform class that wasn't provided (§A4.7) |
| FAILED/UNKNOWN, or a link check fails | anything | pre-existing, not the PR's fault: counted, listed only with `--show-preexisting` (as INFO findings with `preexisting: true`, which never affect the exit code) |

Consumer classes are all classes of the classpath artifacts outside the target, including copies shadowed by an earlier duplicate; platform and JDK classes are not consumers.

Resolving *every* reference (not just ones whose owner is a target class) is deliberate. It catches references that go through inheritance, e.g. a consumer calling `ConsumerSub.foo()` where `foo` is inherited from a target class. Memoization makes this cheap; only references whose resolution path touches a target class can differ, so an optimization that skips references not touching any class defined in old ∪ new is allowed **if** it's provably equivalent.

### A4.3 Hierarchy checks (consumer classes extending/implementing target classes)
For each consumer class `C` whose superclass chain or interfaces include a target class, compare OLD vs NEW and report newly introduced problems:
- Superclass became `final` → **ERROR** (`VerifyError` at class load).
- Superclass became an interface, or an implemented interface became a class → **ERROR** (`IncompatibleClassChangeError`).
- A method `C` overrides became `final` in the target → **ERROR** (`LinkageError`/`VerifyError`).
- `C` is concrete and NEW introduces an abstract method (abstract class method, or interface method without a `default`) that `C` doesn't implement and didn't need to implement in OLD → **ERROR** (`AbstractMethodError` when called).
- An inherited method `C` overrides changed its descriptor (so `C`'s method silently stops overriding) → **WARNING** ("override no longer overrides"). This isn't a crash but often a silent bug; it's cheap to detect. Also reported when the overridden method was removed; not reported for methods whose name already has an ABSTRACT_NOT_IMPLEMENTED error (a changed interface method would otherwise give both).
- Superclass became an interface, interface became a class, or superclass removed: reported by the reference check of §A4.2 (superclass/interfaces are TYPE references), so not repeated here.
- Problems that already existed in OLD are counted as pre-existing (and listed with `--show-preexisting`), like references. The same applies to the Mixin checks of §A4.5.
- Superclass removed → covered by class resolution (**ERROR**).

### A4.4 Outgoing check (target → classpath)
Resolve every reference **from NEW target classes** in the NEW world. Report as **ERROR** each reference that fails to resolve **and** whose owner (or resolution path) is in another classpath artifact, unless the same reference (same owner/name/desc) also failed from OLD target classes in the OLD world.
"Fails" includes failing link checks; the finding's code is OUTGOING_UNRESOLVED and its message starts with the underlying code (e.g. `MISSING_METHOD:`). A missing owner class counts as "in another classpath artifact" when that artifact owns the class's package (§A3.5). Platform and JDK classes aren't classpath artifacts, so references into them are never outgoing findings.

This catches a PR that compiles against a newer development version of a dependency than the one on the classpath. Report the classpath version of the dependency artifact in the message.

### A4.5 Mixin checks (opt-in: `--mixins`)
These checks run **only when `--mixins` is given**. Without it, mixin classes are still indexed (and still checked as ordinary bytecode, e.g. their method calls), but their annotations are not evaluated and no `MIXIN_*` findings are produced.

See §A5 for extraction. Annotation strings are checked after refmap remapping (§A5), so mixins in obfuscated jars are compared against the names actually in the bytecode. For every **consumer mixin** whose target is a target-artifact class, compare OLD vs NEW and report newly broken items:
- Target class missing → **ERROR**, or **WARNING** if the mixin is `@Pseudo`.
- `@Shadow` field/method not found in the target class (apply the `prefix`, default `shadow$`, and `aliases`) → **ERROR**. The lookup also searches the target's superclasses (and superinterfaces for methods), so a member moved up the hierarchy isn't reported; the same applies to `@Accessor`/`@Invoker`. `@Overwrite` and injector selectors only consider methods declared in the target class.
- `@Overwrite` target method missing → **ERROR**.
- `@Accessor` / `@Invoker`: target field/method missing (name from annotation value, or derived from the method name: `getX`/`isX`/`setX` → `x`, `callX`/`invokeX` → `x`), or type incompatible → **ERROR**.
- Injector annotations (`@Inject`, `@Redirect`, `@ModifyArg`, `@ModifyArgs`, `@ModifyVariable`, `@ModifyConstant`, MixinExtras `@WrapOperation`, `@WrapWithCondition`, `@ModifyExpressionValue`, `@ModifyReturnValue`, `@WrapMethod`, …):
  - The `method` selectors (and `target = @Desc` where used) match **zero** methods in the target class in NEW but matched in OLD → **ERROR**, unless `require = 0` is explicitly set → **WARNING**.
  - `@At` with `value` in `INVOKE`, `INVOKE_ASSIGN`, `INVOKE_STRING`, `FIELD`, `NEW`: the matched target method(s) in NEW no longer contain any instruction matching `@At.target` (respect `opcode` for FIELD; respect `ordinal` by requiring count > ordinal), but did in OLD → **ERROR** (or **WARNING** if `require = 0`). This is the "PR refactored the method a mixin injects into" case.
  - Only the target method's bytecode is checked: `@At` targets are not resolved on the classpath, since mixins often point at code that isn't there (e.g. bug-fix mods patching other mods).
  - `HEAD`, `RETURN`, `TAIL` always match if the method matches.
  - `@Slice`, `@ModifyConstant` constants, `@Local` captures: **out of scope for v1**. Note them as limitations; don't report.
- Selector syntax to support: `name`, `name(desc)ret`, `Lowner;name(desc)ret`, `owner.name`, `<init>`, `<clinit>`, wildcards `*` and `name*`, and the regex form `/regex/`. As in Mixin, whitespace in a selector is ignored, except inside the regex forms. Unparseable selectors → INFO finding, never a crash.
  - As in Mixin, `name*` (also `name+`, `name{n}`) is a quantifier meaning "every overload of `name`", not a prefix wildcard. `name:desc` selects a field; `name=/…/ desc=/…/ owner=/…/` regex parts are supported too.
- Codes: `@Overwrite` target missing is MIXIN_OVERWRITE_TARGET_NOT_FOUND; an unparseable selector is MIXIN_SELECTOR_INVALID (INFO, always reported, never failing). `expectedRuntimeError` names the Mixin exception (`InvalidMixinException`, `InvalidInjectionException`, `InvalidAccessorException`); it's empty for soft problems (`require = 0`, `@Pseudo`).
- A member annotated `@Dynamic` (its target is added at runtime, e.g. by another mixin or a transformer) gets no target-not-found finding: MIXIN_SHADOW_TARGET_NOT_FOUND, MIXIN_OVERWRITE_TARGET_NOT_FOUND, MIXIN_ACCESSOR_TARGET_NOT_FOUND, MIXIN_TARGET_METHOD_NOT_FOUND and MIXIN_AT_TARGET_NOT_FOUND are skipped for it. MIXIN_SELECTOR_INVALID is still reported.

With `--mixins`, mixins that the **target artifact itself** contains, applying to other artifacts, are also checked as part of the outgoing check (§A4.4): their target classes and members must exist on the classpath (`@At` targets excepted, as above).

### A4.6 Reflection checks (opt-in: `--reflection`)
These checks run **only when `--reflection` is given**. Without it, no `REFLECTION_*` findings are produced.

Code that couples to other artifacts through reflection breaks just as hard, only later. Its findings are **ERRORs**. Only strings that a reflection API call consumes (as a class or member name) are checked; other string constants are not, even if they look like class names.

**Reflection facts.** Within a single method, find the calls to a list of **reflection APIs** whose arguments are constants, using a data-flow analysis of the method body (no interprocedural analysis). Each such call is a **reflection fact**, stored as a REFLECTION reference (§A3.3) with its line:
- the class: `ldc Type`, `Class.forName` of a constant string, or a primitive's `X.TYPE`;
- the member names: a constant `String`, or a constant `String[]` meaning "any of these names";
- when the API takes them and they're constant, the member's types: a `Class[]` of parameter types (`null` counts as none), a `MethodType.methodType(...)` of constants, or a field type `Class`.

A call whose class or names aren't constant gives no fact; non-constant types only leave the descriptor out. Only methods that call a reflection API are analysed, so this costs little. Facts are extracted when jars are read: for an index file, by the `index` command (§A6.2).

The **built-in list contains only JDK APIs**: `Class.forName`, `Class.getField/getDeclaredField/getMethod/getDeclaredMethod/getConstructor/getDeclaredConstructor`, and `MethodHandles.Lookup.findVirtual/findStatic/findSpecial/findGetter/findSetter/findStaticGetter/findStaticSetter/findConstructor`. Ecosystems add their own helper APIs in the config file (`reflectionApis`, §A4.10), e.g. Part B adds the Forge reflection helpers.

**Matching.** A lookup finds:

| Lookup | APIs | Where it looks |
|---|---|---|
| class | `Class.forName`, `kind: class` | the named class; with several names, any of them |
| field | `getField`, `Lookup.findGetter/findSetter/findStaticGetter/findStaticSetter`, `kind: field` | the class and its supertypes: a field with one of the names, and the field type when known |
| declared field | `getDeclaredField`, `kind: field` + `declared: true` | the class only |
| method | `getMethod`, `Lookup.findVirtual/findStatic/findSpecial`, `kind: method` | the class and its supertypes: a method with one of the names, and the parameter types (and return type, from a `MethodType`) when known |
| declared method | `getDeclaredMethod`, `kind: method` + `declared: true` | the class only |
| constructor | `getConstructor`, `getDeclaredConstructor`, `Lookup.findConstructor` | `<init>` with the parameter types; skipped when they aren't known |

Not checked (v1): access (`getField` only finds public fields) and static vs instance for `Lookup.find*`.

**Findings** (diff mode):
- **REFLECTION_CLASS_MISSING:** a class lookup none of whose names exists in NEW while one of them was an OLD target class.
- **REFLECTION_FIELD_MISSING** (field lookups) and **REFLECTION_METHOD_MISSING** (method and constructor lookups): the lookup's class is a target class that exists in both worlds, and the member is found in OLD but not in NEW. A removed class is reported as MISSING_CLASS or REFLECTION_CLASS_MISSING instead. A member already missing in OLD is pre-existing.
- `expectedRuntimeError` is `java.lang.ClassNotFoundException`, `java.lang.NoSuchFieldException` or `java.lang.NoSuchMethodException` for the built-in APIs, and empty for `reflectionApis` helpers, which usually wrap or swallow the exception.

**Limitations (v1):** helpers that rewrite names before looking them up (e.g. Forge's `ObfuscationReflectionHelper`, which maps obfuscated vanilla names to SRG names) are checked with the names as written; lookups whose class comes from `getClass()`, a field or a parameter aren't checked.

### A4.7 Running without platform classes
Without `--platform`, lookups that reach platform classes are `UNKNOWN`. Because of the old/new diffing, that's only noisy in one case: a member removed from a target class that extends a platform class (NEW lookup falls through to the missing platform class → `RESOLVED → UNKNOWN`, reported as WARNING). With platform jars, this becomes a definite answer.

An index file (§A6) is the intended place for platform classes: they're indexed once with the classpath and every CI run gets them for free.

Reports print a one-line notice when no platform classes were provided.

### A4.8 Whole-classpath mode (`--all`)
`check-linkage --all` resolves every reference in the classpath against the classpath itself (no old/new diff) and reports every `FAILED` reference and failing link check as an ERROR. `UNKNOWN` results are counted, and listed as INFO findings with `--show-unknown`. Hierarchy, outgoing and Mixin checks apply in their non-diff form (e.g. a mixin selector that matches nothing).
In this mode, the outgoing check is part of the reference check (every reference is checked anyway), OVERRIDE_LOST has no non-diff form, and a mixin whose target class can't be decided counts as unknown.

The reflection checks (§A4.6) report, as ERRORs:
- REFLECTION_CLASS_MISSING for a class lookup none of whose classes exists, where each is **definitely missing**: in a package the classpath owns (§A3.5).
- REFLECTION_FIELD_MISSING / REFLECTION_METHOD_MISSING for a member lookup whose class exists but whose member doesn't.
- A lookup whose class, or a supertype it searches, isn't on the classpath or platform counts as unknown.

It lists everything that's *already* broken in a classpath. That's useful on its own (a "health report" for a set of artifacts), and it explains "pre-existing" counts in PR reports.

### A4.9 Findings and reports
A **Finding**:
```
severity      ERROR | WARNING | INFO
code          e.g. MISSING_CLASS, MISSING_METHOD, MISSING_FIELD, STATIC_MISMATCH,
              MIXIN_OVERWRITE_TARGET_NOT_FOUND, MIXIN_SELECTOR_INVALID (§A4.5),
              ITF_MISMATCH, ILLEGAL_ACCESS, FINAL_FIELD_WRITE, ABSTRACT_INSTANTIATION (`new` on an
              abstract class or interface), CLASS_INTERFACE_MISMATCH (superclass is an interface, or
              implemented interface is a class), FINAL_CLASS_EXTENDED,
              FINAL_METHOD_OVERRIDDEN, ABSTRACT_NOT_IMPLEMENTED, OVERRIDE_LOST,
              MIXIN_TARGET_CLASS_NOT_FOUND, MIXIN_SHADOW_TARGET_NOT_FOUND, MIXIN_TARGET_METHOD_NOT_FOUND,
              MIXIN_AT_TARGET_NOT_FOUND, MIXIN_ACCESSOR_TARGET_NOT_FOUND, OUTGOING_UNRESOLVED,
              LAMBDA_INTERFACE_MISMATCH, REFLECTION_CLASS_MISSING, REFLECTION_FIELD_MISSING,
              REFLECTION_METHOD_MISSING (§A4.6),
              PLATFORM_UNKNOWN, ANNOTATION_TYPE_MISSING, ANNOTATION_TYPE_CHANGED,
              ANNOTATION_RETENTION_CHANGED, ANNOTATION_ELEMENT_MISSING, ANNOTATION_ELEMENT_TYPE_MISMATCH,
              ANNOTATION_ELEMENT_REQUIRED, ANNOTATION_ENUM_CONSTANT_MISSING,
              ANNOTATION_CLASS_VALUE_MISSING (§A4.11)
consumerArtifact, consumerVersion, consumerClass, consumerMethod, lines, sourceFile, sourceUrl
via           how the reference was reached (DIRECT | INVOKEDYNAMIC | CONSTANT_DYNAMIC | LDC)
preexisting   true only for findings listed by --show-preexisting
targetArtifact, targetMember (owner.name desc)
expectedRuntimeError  e.g. "java.lang.NoSuchMethodError"
message       human readable
```
Deduplicate: identical `(code, consumerClass, consumerMethod, targetMember)` collapse into one finding listing all line numbers.

Group in reports: the `text` and `markdown` renderers show one entry per problem, that is per (consumer artifact, severity, code, target member, message), with every consumer method where it occurs listed under it (each with its lines, source link and runtime error). The JSON report keeps one finding per consumer method. Report counts (the verdict, section headings and the JSON `counts` errors/warnings/infos/ignored) count problems; `preexisting` and `unknown` count references.

**Renderers:**
- `text`: for terminals, grouped by consumer artifact.
- `markdown`: for PR comments and CI job summaries. Starts with a one-line verdict and counts by severity, then the classpath `label`/`version` (from the metadata) and a section per consumer artifact, most severe first. Hard cap the size (configurable, default 60 000 chars to fit a GitHub comment) with "N more findings in the full report". Include a hidden marker `<!-- bytesearch-report -->` so CI can update a comment in place.
  The cap is set with `--markdown-limit <chars>`. The output is ASCII-only (GitHub emoji shortcodes such as `:x:`), so it survives any console or file encoding. Pre-existing findings (with `--show-preexisting`) and ignored findings (with `--show-ignored`) go into their own sections at the end.
  When the consumer artifact has a `sourceUrlTemplate`, link each location with it. Skip the link when the source file isn't `.java` (the template assumes a Java source layout) unless the template doesn't use `{path}`.
- `text` and `markdown` show, below the verdict, the number of counted problems per finding code (most frequent first; pre-existing and ignored findings aren't included).
- `json`: the full finding list plus run metadata (tool version, inputs with sha256, classpath label/version, timings, counts, pre-existing count), with each artifact's `attributes`.

### A4.10 Config file (`bytesearch.json`)
Optional, passed with `--config` (CI integrations decide where it lives, e.g. the PR repository root):
```json
{
  "ignore": [
    { "code": "MISSING_METHOD", "consumerArtifact": "SomeArtifact", "target": "com/example/Foo#bar*", "reason": "fix pending, see #123" }
  ],
  "severity": { "OVERRIDE_LOST": "INFO" },
  "ignorePackages": ["shadow/", "com/google/"],
  "reflectionApis": [
    { "owner": "com/example/ReflectUtil", "name": "findField", "kind": "field", "declared": true,
      "classArg": 0, "nameArgs": [1] }
  ]
}
```
- Ignored findings are counted separately and never affect the exit code. The text and markdown reports show only their count unless `--show-ignored` is given, which lists them with their reason. The JSON report always contains them (`ignored: true`).
- In an `ignore` entry, `code`, `consumerArtifact` and `target` are optional (absent = any). `target` uses the pattern syntax of §A7; a pattern without `#member` matches the class and all its members.
- `severity` overrides apply to every finding with that code, except pre-existing ones.
- `ignorePackages` adds to `--ignore-package`.
- `reflectionApis` adds to the built-in JDK list (§A4.6). Each entry describes one static or instance method by `owner` (dotted or internal name) and `name`; `desc` may be added to pick one overload. Argument indexes don't count the receiver.
  - `kind` (required): `class`, `field` or `method`, what the helper looks up.
  - `classArg`: the index of the `Class` argument; required for `field` and `method`, not allowed for `class`.
  - `nameArgs` (required): the indexes of the name arguments (member names, or class names for `class`), where a `String[]` argument means "any of these names".
  - `declared` (optional, `field` and `method` only): `true` if the helper only finds members the class declares itself, like `getDeclaredField`; by default supertypes are searched too.
  - `paramTypesArg` (optional, `method` only): the index of a `Class[]` argument holding the parameter types.
  - An invalid entry is a usage error (exit code 2).
- Several `--config` files may be given and are merged in order (an ecosystem-wide config, then a repository's own).

### A4.11 Annotation checks (opt-in: `--annotations`)
These checks run **only when `--annotations` is given**. Without it, no `ANNOTATION_*` findings are produced.

The JVM never links annotations. A broken annotation use doesn't fail when the class loads: either the reflection API ignores it without a word, or reading it throws. Frameworks that find code through annotations (event buses, dependency injection, serializers, Mixin) then stop seeing that code, or fail when they read it. ANNOTATION_ELEMENT_TYPE_MISMATCH, ANNOTATION_ELEMENT_REQUIRED, ANNOTATION_ENUM_CONSTANT_MISSING and ANNOTATION_CLASS_VALUE_MISSING are **ERROR**s, since reading the annotation throws. The other codes are **WARNING**s: they make reflection silently miss an annotation or a value, so nothing fails and the effect depends on who reads the annotation. The config file can change these severities (§A4.10).

**What is checked.** Every annotation use in a consumer class whose annotation type is a target class, in OLD or NEW:
- uses on the class, its fields, its methods and its method parameters;
- both retentions: `RUNTIME` (read by reflection) and `CLASS` (read by bytecode tools such as Mixin or annotation scanners);
- nested annotations and annotation arrays, recursively.

Enum constants and classes named by values (ANNOTATION_ENUM_CONSTANT_MISSING, ANNOTATION_CLASS_VALUE_MISSING) are checked in every annotation use, whatever its annotation type, when they name a target class.

Each use is compared against the annotation type in OLD and in NEW. A problem that's new in NEW is reported. A problem already present in OLD counts as pre-existing, as in §A4.2.

| Code | Severity | NEW problem (absent in OLD) | What happens at runtime (`expectedRuntimeError`) |
|---|---|---|---|
| ANNOTATION_TYPE_MISSING | WARNING | The annotation type is gone | Silently ignored by reflection (empty) |
| ANNOTATION_TYPE_CHANGED | WARNING | The type is no longer an annotation interface (no `ACC_ANNOTATION`) | Silently ignored by reflection (empty) |
| ANNOTATION_RETENTION_CHANGED | WARNING | The type's retention went from `RUNTIME` to `CLASS`/`SOURCE` | Invisible to reflection (empty) |
| ANNOTATION_ELEMENT_MISSING | WARNING | The use sets element `x`, and NEW has no method `x()` | The value is silently dropped (empty) |
| ANNOTATION_ELEMENT_TYPE_MISMATCH | **ERROR** | The stored value's kind doesn't match `x()`'s return type in NEW | `java.lang.annotation.AnnotationTypeMismatchException` |
| ANNOTATION_ELEMENT_REQUIRED | **ERROR** | The use doesn't set `x`, and `x()` has no default in NEW | `java.lang.annotation.IncompleteAnnotationException` |
| ANNOTATION_ENUM_CONSTANT_MISSING | **ERROR** | An enum value names a target enum constant that's gone in NEW | `java.lang.EnumConstantNotPresentException` |
| ANNOTATION_CLASS_VALUE_MISSING | **ERROR** | A `Class` value names a target class that's gone in NEW | `java.lang.TypeNotPresentException` |

- **Matching value kinds to element types:**
  - a primitive, `String` or `Class` matches the same type;
  - an enum constant matches the same enum type;
  - a nested annotation matches the same annotation type;
  - an array matches an array of a matching component type. A single value doesn't match an array type: javac always stores an array for an array-typed element (even for `@A(x = 1)`), and the JDK's annotation parser rejects a single value for one, so a stored single value means the element changed from `T` to `T[]`.
- **Annotation types the consumer declares itself:** their `default` values are checked like uses, for the two `…_MISSING` value codes.
- **Location:** a finding's `consumerMethod` is the annotated method, or the method whose parameter is annotated. It's empty for class and field annotations, and the message names the annotated element (e.g. `on field c/User.handler`). Annotations have no line numbers.

**Whole-classpath mode (`--all`).** Only these are reported, for annotation types the world resolves (classpath, platform or JDK; uses of types that can't be found are skipped):
- ANNOTATION_ELEMENT_MISSING
- ANNOTATION_ELEMENT_TYPE_MISMATCH
- ANNOTATION_ELEMENT_REQUIRED
- ANNOTATION_ENUM_CONSTANT_MISSING
- ANNOTATION_CLASS_VALUE_MISSING

An enum or class value whose class can't be found is reported only when the class is definitely missing (in a package the classpath owns, §A3.5); otherwise it counts as unknown and is listed with `--show-unknown`.

ANNOTATION_TYPE_MISSING has no non-diff form. Annotation types that are intentionally absent at runtime are common, e.g. compile-only nullness or tooling annotations. A missing type is never an error, so reporting each one would only add noise.

**Limitations (v1):**
- type annotations (`RuntimeVisibleTypeAnnotations`) aren't checked;
- repeatable-annotation containers are checked as ordinary annotations;
- `@Target` changes aren't checked, because the runtime doesn't enforce them;
- string values that name classes or members are left to §A4.6.

---

## A5. Mixin metadata extraction
- A mixin class is any class annotated (visible or invisible) with `Lorg/spongepowered/asm/mixin/Mixin;`. Targets come from `value` (types) and `targets` (strings, dotted or internal names, `$` for inner classes). Record `priority` (informational) and `remap` (see refmaps below).
- Every `@Mixin` class is checked. Mixin config JSONs aren't read: many projects register mixins programmatically, so a config says nothing reliable about whether a mixin is applied.
- Per member: `@Shadow` (+`prefix`, `aliases`), `@Overwrite`, `@Unique`, `@Dynamic`, `@Accessor`, `@Invoker`, and all injector annotations with their `method`, `target`, `at` (`value`, `target`, `opcode`, `ordinal`, `remap`), `require`, `expect`, `allow`, `remap`.
- **Refmaps.** Mixin annotations are written with development names; a jar shipped with obfuscated names (e.g. reobfuscated mods) carries a refmap that Mixin uses at runtime to translate them. Read every jar entry whose name ends in `refmap.json` (`mixins.x.refmap.json`, Fabric's `x-refmap.json`): its top-level `"mappings"` object maps a mixin class (internal name) to annotation string → remapped string. A refmap applies to the mixin classes of the jar (nested jar) it's in; when several map the same string, the first one wins. Unreadable refmaps produce a warning.
  - Effective `remap`: `@Mixin.remap` (default `true`); an injector, `@Accessor` or `@Invoker` without an explicit `remap` inherits the `@Mixin`'s, and an `@At` without one inherits its injector's. An explicit `remap` always wins, so `@Mixin(remap = false)` with `@Inject(remap = true)` is remapped.
  - When `remap` is in effect, these strings are looked up in the refmap (with whitespace removed, as Mixin writes refmap keys) and checked in their remapped form, falling back to the string as written when there's no entry: `@Mixin(targets)` strings, injector `method` selectors, `@At.target`, and `@Accessor`/`@Invoker` target names (the explicit value or each name derived from the method name; the remapped value is a member selector such as `field_1_a:I`, of which only the name is used). Reports show both forms (`"tick" (remapped to "…")`).
  - Not remapped: `@Shadow` and `@Overwrite` members, which the obfuscation step renames in the mixin's own bytecode, so their names already match.
  - **Limitations (v1):** refmap `"data"` contexts (per-environment mappings) are ignored, only `"mappings"` is used; `@Desc` selectors aren't remapped.
- Annotation package names to recognise: `org.spongepowered.asm.mixin.*`, `org.spongepowered.asm.mixin.injection.*`, `org.spongepowered.asm.mixin.gen.*`, `com.llamalad7.mixinextras.injector.*` (including `v2` and `wrapoperation`), `com.llamalad7.mixinextras.sugar.*`. Keep the list in one place so it's easy to extend.

---

## A6. Index file

### A6.1 Why
Reading a few hundred jars (several hundred MB) in every CI run is slow and wasteful, and so is providing platform classes to every run. Instead, a classpath can be indexed **once** into a single **index file** (`.bsindex`). CI runs read only that file plus the PR's own jars, and run `check-linkage --index` against it.

Other benefits:
- Platform classes are indexed once into the file, so every CI run gets them for free (§A4.7).
- The file contains the indexed version of every artifact, so "baseline = indexed version" needs no extra input.
- `search`/`usages` work from the index file too, so anyone can run classpath-wide searches locally in seconds from one file.

### A6.2 Contents
The index file is the serialized index of a World (§A3.4): every classpath artifact plus platform artifacts. It must hold **everything any analysis needs from classpath/consumer artifacts**, and nothing that's only needed from the target's old/new jars (those are always parsed from jars):
- **Header:** `formatVersion` (integer, bumped on any incompatible change), `toolVersion`, creation time, the metadata file's `label` and `version`.
- **Artifacts:** `name`, `version`, `sourceUrlTemplate`, `attributes`, `filename`, `sha256`, origin (outer/nested jar), and the metadata `missing` list so reports can say what wasn't checked.
- **Classes:** name, access, super, interfaces, source file, nest host/members, and every class-level annotation (visible and invisible) with all its values.
- **Members:** fields and methods with name, descriptor and access flags, and every field, method and method parameter annotation (visible and invisible) with all its values. For each method of an annotation interface, whether it has a default (`AnnotationDefault`), and the default value (§A4.11).
- **References** per method: kind, owner, name, desc, opcode, `itf` flag, line numbers. That's also enough to evaluate `@At(INVOKE/FIELD/NEW)` against classpath method bodies for the outgoing mixin check, since `@At` matching only needs those instructions. Method bodies themselves aren't stored.
- **Annotation data, Mixin data and reflection facts are always stored**, even though their checks are opt-in, so `--annotations`/`--mixins`/`--reflection` work against any index file.
- **Mixin refmap mappings** per artifact (§A5): mixin class → annotation string → remapped string.
- **Reflection facts** extracted per §A4.6, for the **built-in** JDK APIs and for any `reflectionApis` in configs given to the `index` command. They're stored as REFLECTION references of their methods (§A3.3). The header records the `reflectionApis` the index was built with: `check-linkage --reflection --index` with a config whose `reflectionApis` the index doesn't have fails with exit code 2 and says to rebuild the index with that config, since the facts for those APIs aren't in it.
- **String constants** per artifact, deduplicated, with locations (for `search --strings` and §A4.6). They're stored as the STRING_CONSTANT references of each method (so with class, method and line), and each string is stored once per artifact in its string pool.

### A6.3 Format
- Compact binary format organized as **one section per artifact**, plus the header and an artifact table of contents (offsets) so an artifact can be loaded or skipped individually. Each section has its own string pool (rather than one per file), so sections are self-contained; strings are interned across artifacts when loaded.
- Compressed with a pure-Java codec (gzip/Deflater by default; no native libraries). The header with the table of contents and each section are deflated separately, so skipping an artifact doesn't mean inflating it. Report the size; budget is roughly **< 150 MB compressed** for ~250 jars, to be measured in M3 and revisited if exceeded.
  - Measured in M3 on 248 jars from a Gradle cache (1.3 GB, 265 artifacts with nested jars, 328,802 classes): 135.5 MB, built in 6 s, loaded in 0.9 s (parsing the jars: 3.6 s).
- The file starts with a magic number, `formatVersion` and `toolVersion`; every future format must keep that prefix, so any tool version can say which version a file needs.
- Loading a whole index file must take well under the 2 minute CI budget (target: < 20 s on a GitHub runner).
- Reading must reject a mismatched `formatVersion` with a clear error stating which tool version is needed (exit code 2).
- Keep the reader/writer behind an interface so the format can change (or a SQLite export can be added for external tools) without touching analyses.
- The `index` command always builds the file from scratch. `update-index` builds a new file from an existing one plus jars that replace some of its artifacts (incremental build, §A6.4). The output is written to a temporary file first, so a reader never sees a partial file and `--out` may name the file being replaced (`update-index` without `--out` replaces its `--index` file this way).

### A6.4 Commands
```
bytesearch index
  --classpath, -cp <jar|dir>... the jars to index
  --platform <jar|dir>...       platform classes
  --metadata <file>             optional metadata file (§A3.2)
  --config <file>...            optional, for extra reflectionApis to extract
  --out <file>                  e.g. my-classpath.bsindex
  --info-out <file>             optional: writes the info JSON below
  --no-log                      don't print the progress (§A8)

bytesearch update-index                     incremental build (below)
  --index <file>                the index file to update
  --new <jar|dir>...            the jars that replace index artifacts
  --metadata <file>             optional metadata file (§A3.2) for the jars
  --out <file>                  optional: the new index file; default: replace the --index file
  --info-out <file>             optional: writes the info JSON below
  --no-log                      don't print the progress (§A8)

bytesearch index-info <index file>   print header, artifacts, versions, sizes
  --json                        print the info JSON below instead
```
**Info JSON** (`--info-out`), for CI workflows that publish and consume index files:
```json
{ "formatVersion": 1, "toolVersion": "0.3.0", "sha256": "<of the .bsindex file>",
  "label": "GTNH daily", "version": "2.10.0-nightly-2026-12-11",
  "created": "...", "artifacts": 248, "missing": ["SomePrivateMod"] }
```
`artifacts` counts every artifact in the index: classpath and platform, nested jars included. Publishing steps may add fields (such as download URLs) before uploading it; the tool never reads URLs.

**Incremental builds** (`update-index`): writes a new index file made of the given index file's artifacts, with the given jars replacing some of its **classpath** artifacts. It's for updating a published index when one artifact has a new release, without the other jars or the platform classes.
- **Only replacing:** each jar replaces the classpath artifacts with the same top-level name (nested jars included), at their place in the lookup order, by the same rule as `check-linkage --index --classpath` (§A4.1). Every other artifact is copied as it is, with the identity it was indexed with. A jar that matches no classpath artifact is an error (exit code 2, naming the jar and the name it got), and so are two jars with the same name: nothing is ever added, so a wrong or missing metadata name can't silently put a second copy on the classpath. Platform artifacts can't be replaced; that needs a full build.
- **No `--classpath`, `--platform` or `--config`:** giving any of them to `update-index` is a usage error (exit code 2). The message says that the jars are given with `--new`, and that changing the platform classes or the reflection APIs needs a full build with `index`.
- **Names come from metadata:** a jar without a metadata entry is named after its file (§A3.2), which usually won't match the name stored in the index, so it would be refused. Workflows pass `--metadata`. Its entries apply to the jars only; entries whose `name` is an artifact kept from the index aren't reported as unmatched, so the metadata of the whole classpath can be passed with a single jar.
- **Header:** `label`, `version` and `missing` come from `--metadata` when it has them (`missing` as a whole), otherwise from the index file. `toolVersion` and the creation time are the new ones.
- **Reflection APIs:** the jars are parsed with the `reflectionApis` recorded in the index header, so every artifact has facts for the same APIs.
- **Tool version:** an index file written by a different `toolVersion` is refused (exit code 2, naming both versions), even with the same `formatVersion`: what is extracted from jars can change between versions, and one file must not mix the two. Do a full build instead.
- The result must be the same as a full build: `update-index --index index(A, B) --new B'` gives the same artifacts, header (except the creation time) and analysis results as `index(A, B')`.

### A6.5 Tool/index version coupling
A CI workflow that downloads a published index should run **the same tool version that built it** (`toolVersion` in the info JSON), unless it pins a version. If the tool can't read the index (format mismatch), it exits with code 2 and a clear message naming the required version, so workflows can report an infrastructure error rather than a PR failure.

---

## A7. Commands: `search` and `usages`
Queries over the index of one World (`--index`, or `--classpath` + optional `--platform`/`--metadata`). Output in `text` (default), `json` or `markdown`, grouped by artifact.
```
bytesearch search (--index <file> | --classpath <jar|dir>...) <query options>
  --refs-to <pattern>        all references (calls, field accesses, type uses, method handles,
                             mixin @At targets) to matching classes/members
  --mixins-into <pattern>    mixin classes targeting matching classes, with each injector and
                             what it targets
  --subclasses-of <class>    direct and transitive subclasses / implementors
  --overrides <pattern>      methods overriding a matching method
  --defines <pattern>        where a class/member is defined (shows duplicates across artifacts)
  --duplicates               classes defined in more than one artifact
  --strings <regex>          string constants matching regex, with location
  --artifact <name>...       restrict the *searched* (consumer) side to these artifacts
```
**Pattern syntax** (shared by search and the config file): `owner` or `owner#member` or `owner#member(desc)`. The owner is an internal or dotted class name, and `*` (within a segment) and `**` (across packages) are allowed. Example: `com/example/util/Helpers#get*`, `com.example.api.**`.

Also add:
```
bytesearch usages --target <jar> (--index <file> | --classpath <jar|dir>...)
```
This lists every member of the target artifact used by other artifacts (with counts and the using artifacts), plus mixins into it. It's the target artifact's de-facto API surface and is useful for maintainers before a refactor. It should reuse the same index and query machinery.

**Extensibility requirement:** queries and analyses are implemented against small interfaces (e.g. `Query { Stream<Result> run(Index) }`, `Analysis { List<Finding> run(Context) }`), registered in one place, with shared pattern parsing and rendering, so adding a new search is a single class plus a CLI option. Document how to add one in `CONTRIBUTING.md`.

---

## A8. Performance
- Parse jars in parallel. Keep the reference storage compact (e.g. intern strings, store references per method in arrays). A classpath of ~250 jars must fit in a 4 GB heap.
- The index file (§A6) is the cache: CI runs using `--index` never parse classpath jars. Measure and report index file size and load time.
- Always print timings per phase. `index` and `check-linkage` print their progress to standard output, so it shows in CI logs: the index file's `index-info` text (the one read, or for `index` the one written), the artifacts parsed from jars (`check-linkage`), the timings and the warnings. When `check-linkage` writes a report to standard output (a `--format` with no `--output`), its progress goes to standard error instead, so the report stays clean. `--no-log` turns the progress off; warnings then go to standard error.

---

## A9. Testing
1. **Fixture-based unit/integration tests.** Use Gradle source sets (or in-test `javax.tools` compilation) to build small fixture jars: `target-old`, `target-new`, `consumer`, plus stub copies of the Mixin/MixinExtras annotations (same package and class names) so fixtures don't need the real Mixin library. At least one test per finding code, including:
   - method removed / renamed / descriptor changed; field removed / type changed; class removed / moved package
   - static ↔ instance change; class ↔ interface change; visibility reduced (private, package, protected cases)
   - final added to class / method / field (with consumer write)
   - abstract method added to a class/interface implemented by a consumer; default method added (must **not** be reported)
   - method moved to a superclass in the target (must **not** be reported)
   - inherited-member call through a consumer subclass
   - `invokedynamic` (§A3.3.1), each as its own test:
     - lambda whose body calls a removed method (ordinary instruction inside the synthetic lambda method)
     - static method reference (`Foo::bar`) to a removed method, and to a method whose descriptor changed
     - instance method reference to a method that became static (handle tag mismatch)
     - constructor reference (`Foo::new`) to a removed constructor
     - functional interface from the target whose abstract method was renamed / changed, implemented by a consumer lambda (`LAMBDA_INTERFACE_MISMATCH`)
     - custom bootstrap method in the target removed or changed
     - `MethodType` bootstrap argument referencing a removed class
     - `ConstantDynamic` (generate with ASM; javac doesn't emit it for ordinary code), including a nested one
     - unchanged lambdas and method references produce **no** findings
   - pre-existing breakage (must be suppressed unless `--show-preexisting`)
   - `--all` mode on a classpath with known broken references
   - each Mixin case in §A4.5, including `@Pseudo`, `require = 0`, `@At(INVOKE)` target removed from method body, accessor name derivation
   - each `ANNOTATION_*` code (§A4.11), with RUNTIME and CLASS retention: a removed element still set by a consumer, an element that loses its default, an enum constant removed while a consumer uses it; `--all` doesn't report a missing compile-only annotation type
   - outgoing reference to a missing member of a classpath artifact
   - reflection checks, with the built-in JDK APIs and with `reflectionApis` entries of each kind from a config file, in diff and `--all` mode; an index file built without a config's `reflectionApis` (exit code 2)
   - the same broken mixin, reflection and annotation fixtures produce **no** `MIXIN_*` / `REFLECTION_*` / `ANNOTATION_*` findings without `--mixins` / `--reflection` / `--annotations`, and do with them
   - metadata file: names/versions/attributes/source links in reports, unmatched entries, `missing` list
   - nested jars, duplicate classes, unparseable class file
2. **Self-consistency test:** `check-linkage` with `--old` == `--new` over a real classpath must yield zero ERRORs (document how to run it; not part of unit tests because it needs a real classpath).
3. Golden-file tests for the markdown and JSON renderers.
4. **Index round-trip:** for the fixture jars (and, manually, a real classpath), `check-linkage` must give identical findings whether the classpath comes from `--classpath` jars or from an index file built from those jars. Also test that an index file with a different `formatVersion` is rejected cleanly.
5. **Incremental index builds** (§A6.4): for fixture jars, `update-index --index index(A, B) --new B'` (B' with the same metadata name as B) must equal `index(A, B')`: same index summary, and identical `check-linkage` findings from both files. Also test: a jar with nested jars replacing one with different nested jars, header `label`/`version`/`missing` taken from `--metadata` or kept from the index, no unmatched warnings for metadata entries of kept artifacts, the index's `reflectionApis` used for the new jars, and exit code 2 for: a jar matching no classpath artifact, a jar matching only a platform artifact, two jars with the same name, a different `toolVersion`, and each of `--classpath`, `--platform` and `--config`. Without `--out`, the `--index` file is replaced.

---

## A10. Generic CI usage
The tool ships a plain example in `examples/github-actions/check-linkage.yml`, not tied to any ecosystem: build the PR's artifact and the base branch's artifact, get the other artifacts (from a folder, a published index file, or a dependency resolution step), then run:
```
java -jar bytesearch.jar check-linkage --index deps.bsindex --new build/libs/new.jar --old base/build/libs/old.jar \
  --format markdown --output report.md --format json --output report.json
```
and write `report.md` to the job summary. All downloading is done by workflow steps; the tool only reads paths.

**Local usage** (README):
```
java -jar bytesearch.jar check-linkage --classpath path/to/other/jars --new build/libs/my-artifact.jar
java -jar bytesearch.jar check-linkage --index downloaded.bsindex --new build/libs/my-artifact.jar
java -jar bytesearch.jar search --classpath path/to/jars --refs-to 'com/example/Foo#*'
```

---

# Part B — GTNH integration

The index builds (§B2–§B5) live in a dedicated repository, **`GTNewHorizons/ByteSearch-Index`**: its workflow, scripts, config and platform build, with a `README.md` documenting them. Two existing workflows start its builds: DreamAssemblerXXL's `daily-modpack-build.yml` and the shared `GTNH-Actions-Workflows/.github/workflows/release-tags.yml` (one step each, §B5). The PR workflow (§B6) lives in each mod repository's `.github/workflows/`. Nothing here may require changes to the tool's code; if it seems to, the tool is missing a generic feature, and that goes in Part A.

## B1. Background
- GT New Horizons (GTNH) is a Minecraft **1.7.10 / Forge** modpack with ~250 mods (the artifacts), most maintained under the `GTNewHorizons` GitHub org, each in its own repository with its own release cycle.
- Many mods call into other mods directly (not through a public API), extend their classes, or patch them with **Mixins** (UniMixins / SpongePowered Mixin, plus MixinExtras). When a maintainer renames, removes or changes the signature of a member, another mod can crash at runtime. Nothing catches this at compile time, because each mod is built against whatever version of its dependency is declared in its own `dependencies.gradle`.
- Mod bytecode is mostly Java 8 (some mods use Jabel, a few may emit newer class file versions). Release jars are **reobfuscated**: references to Minecraft members use SRG names (`func_12345_a`, `field_12345_b`); Minecraft class names are MCP names (`net/minecraft/tileentity/TileEntity`). Mod classes and mod members are **not** obfuscated, so mod-to-mod references use plain names.
- The pack's contents are defined in the `GTNewHorizons/DreamAssemblerXXL` repository:
  - `releases/manifests/daily.json`:
    ```json
    {
      "version": "daily",
      "config": "2.10.0-nightly-2026-12-11",
      "last_updated": "2026-12-11T13:57:38+00:00",
      "github_mods":   { "GT5-Unofficial": { "version": "5.09.55.72", "side": "BOTH" }, ... },
      "external_mods": { "UniMixins":      { "version": "0.3.1",      "side": "BOTH" }, ... }
    }
    ```
  - `gtnh-assets.json`: `mods[]` entries with `name`, `side`, `source` (absent/`github` vs `curse`/other), `repo_url`, `private`, and `versions[]` entries with `version_tag`, `filename`, `browser_download_url`, `download_url`.
- GTNH builds the pack **daily** with the DreamAssemblerXXL workflow `daily-modpack-build.yml` (details in §B5). It takes the newest release tag of every mod (`generate_daily --update-available`, skipping tags ending in `-pre`). Only daily builds are used by ByteSearch; experimental builds are not checked.
- Every mod repo releases through the shared reusable workflow `GTNewHorizons/GTNH-Actions-Workflows/.github/workflows/release-tags.yml`, called on tag pushes with `secrets: inherit`. It builds the mod, creates a GitHub release for the tag with the jars from `build/libs/` attached ("Release under current tag" step), then publishes to Maven. A mod can only compile against another mod's new version once that version is on Maven, so its GitHub release already exists by then.
- Every GTNH mod repo uses the shared reusable workflow `GTNewHorizons/GTNH-Actions-Workflows/.github/workflows/build-and-test.yml` (workflow name **"Build and test"**). On PRs it uploads `build/libs/` as an artifact named `${{ github.repository_id }}-build-libs`. The same repo has `latest-daily-integration-test.yml`, a `workflow_run`-triggered follow-up that downloads that artifact and posts a commit status. The PR workflow below follows the same pattern.

## B2. Platform classes (Minecraft + Forge)
GTNH's platform classes are Minecraft 1.7.10 + Forge, **in the same naming as release jars** (MCP class names, SRG member names), passed to `index --platform`.

No published jar has them: the Forge universal jar holds its changes to Minecraft only as binary patches against the notch-named vanilla jars (and its own classes reference Minecraft by notch names), RetroFuturaGradle's `srg_merged_minecraft.jar` is unpatched and its `recompiled_minecraft` jar is MCP-named. ByteSearch-Index's `platform/` is a small RetroFuturaGradle project that rebuilds them as Forge does at runtime: apply the universal jar's client and server binary patches to the vanilla jars, add the universal jar's classes, merge both sides, remap notch → SRG with Forge's own access transformers. Its output (plus Minecraft's and Forge's libraries) is kept in ByteSearch-Index's Actions cache (keyed on a hash of `platform/`) and never published. Details in ByteSearch-Index's `README.md`.

## B3. Metadata generator
ByteSearch-Index `make-metadata.py`: a dependency-free Python 3 script that reads **local copies** of a manifest (`daily.json`) and `gtnh-assets.json` and writes a ByteSearch metadata file (§A3.2):
- `label`: `"GTNH <manifest version>"` (e.g. `GTNH daily`), plus ` #<run number>` when `--run-number` is given; `version`: the manifest's `config`.
- `--side <pack side>` (e.g. `CLIENT_JAVA9`) keeps only the manifest entries that pack variant contains (same rules as the assembler's `Side.valid_mod_sides`), so mods that aren't in the indexed zip aren't reported as unmatched.
- For each manifest entry (`github_mods` + `external_mods`): find the assets mod by `name` and the version by `version_tag == version`, and emit `{ file: <version filename>, name, version, attributes: { side, source } }`.
- For mods with a `repo_url` that aren't private: `sourceUrlTemplate` = `<repo_url>/blob/<version_tag>/src/main/java/{path}#L{line}`. Private mods are in the pack, so they get an entry, just without a source link.
- Mods or versions that can't be found, or versions without a file, go to `missing` with a reason.
- `--from <metadata file>` reads an existing metadata file instead of `--manifest`/`--assets`, to apply overrides to it (§B5.3).
- `--override <mod>=<tag>:<file>` (repeatable) replaces that mod's entry with a newer release (§B5.3): `file` (sanitized like the assembler does), `version` = `<tag>`, the old version replaced by `<tag>` in `sourceUrlTemplate` (`/blob/<version>/`), and `attributes.override` = `"true"`. The `label` then ends with ` + <k> newer releases`, `<k>` being the number of entries marked as overrides (e.g. `GTNH daily #1234 + 2 newer releases`); an existing suffix is replaced. An override for a mod that isn't in the metadata is an error.

## B4. GTNH config
ByteSearch-Index `bytesearch-gtnh.json`: the GTNH-wide config passed to `index` and `check-linkage` (each index release carries the copy it was built with, §B5.4; `update-index` reuses the `reflectionApis` recorded in its base index, §A6.4), containing at least `reflectionApis` for Forge's helpers: `cpw/mods/fml/relauncher/ReflectionHelper` (`findField`, `findMethod`, `getPrivateValue`, `setPrivateValue`) and `cpw/mods/fml/common/ObfuscationReflectionHelper` (`getPrivateValue`, `setPrivateValue`), with the right `classArg`/`nameArgs` for each overload. A mod repository's own `bytesearch.json` (repo root, optional) is merged after it.

## B5. Index builds and publishing
The index is built by one workflow, **`rebuild-index.yml` in `GTNewHorizons/ByteSearch-Index`**, and published as a **GitHub release of that repository**. It runs in two modes:
- **`daily`**: a full build from a daily pack, started by DreamAssemblerXXL once a daily build has been published.
- **`release`**: started by a mod's `release-tags.yml` once its tag has been released. It replaces that mod's jar in the current index with an **incremental build** (`update-index`, §A6.4), so a PR that uses another mod's new methods isn't checked against a daily from before they were released.

The published index is therefore always "the latest successful daily + every newer mod release since then" (the **overrides**). The state needed to build the next one is the latest release itself: its index, its metadata (which marks the overrides) and its info JSON (§B5.4). Runs need no other storage, and only the `daily` mode needs the platform classes and the pack's jars.

### B5.1 Triggers
**DreamAssemblerXXL** (`daily-modpack-build.yml`): a step at the end of the `upload` job, after "Publish daily release" and "Push daily changelog in commit to master". It creates a token with DreamAssemblerXXL's GitHub App (`actions/create-github-app-token`, `repositories: ByteSearch-Index`, `permission-actions: write`; the app is installed on ByteSearch-Index) and runs:
```
gh workflow run rebuild-index.yml -R GTNewHorizons/ByteSearch-Index -f mode=daily \
  -f daily_tag=daily-<today> -f daily_run_number=$GITHUB_RUN_NUMBER -f daily_run_id=$GITHUB_RUN_ID -f daxxl_sha=<pushed commit>
```
`daily_tag` is the `GTNH-Daily-Builds` release tag, `daxxl_sha` the commit the daily pushed to `master` (it contains that daily's `releases/manifests/daily.json` and `gtnh-assets.json`). The step has `continue-on-error: true`, so ByteSearch can never fail the daily build. Since it's in the `upload` job, only dailies that passed their tests are indexed.

**`release-tags.yml`** (GTNH-Actions-Workflows, shared by every mod): a last step that runs only if the GitHub release was created ("Release under current tag" gets `id: release`; that step is `continue-on-error`) and the tag is neither a snapshot nor a `-pre` tag:
```yaml
      - name: Trigger ByteSearch index rebuild
        if: ${{ steps.release.outcome == 'success' && env.SNAPSHOT != 'true' && env.PRERELEASE != 'true' && env.BYTESEARCH_TOKEN != '' }}
        continue-on-error: true
        env:
          BYTESEARCH_TOKEN: ${{ secrets.BYTESEARCH_INDEX_DISPATCH_TOKEN }}
        run: |
          GH_TOKEN="$BYTESEARCH_TOKEN" gh workflow run rebuild-index.yml -R GTNewHorizons/ByteSearch-Index \
            -f mode=release -f repository="$GITHUB_REPOSITORY" -f tag="$RELEASE_VERSION"
```
`BYTESEARCH_INDEX_DISPATCH_TOKEN` is an organization secret (callers use `secrets: inherit`): a GitHub App token or fine-grained token with **Actions: write on ByteSearch-Index only**. It can start or cancel index runs; it can't push code, delete releases or touch any other repository. If it's not set, the step does nothing.

### B5.2 Workflow settings
```yaml
on:
  workflow_dispatch:
    inputs:
      mode:             { type: choice, options: [daily, release], required: true }
      daily_tag:        { required: false }   # daily
      daily_run_number: { required: false }   # daily
      daily_run_id:     { required: false }   # daily
      daxxl_sha:        { required: false }   # daily
      repository:       { required: false }   # release, e.g. GTNewHorizons/GTNHLib
      tag:              { required: false }   # release, e.g. 0.6.40
concurrency: { group: bytesearch-index, queue: max }
permissions: { contents: write }
```
- **One run at a time, every run kept:** `queue: max` keeps up to 100 waiting runs (GitHub's limit), so a burst of releases is built one by one. GitHub doesn't guarantee their order, so nothing may depend on it (§B5.3 step 7).
- Inputs are only ever read through `env:`, never pasted into scripts as `${{ inputs.* }}`, and are checked against strict patterns before use. Anyone holding the dispatch token can send them, so `release` mode checks the release really exists (§B5.3), and jars are only ever downloaded from real GTNewHorizons releases.
- The ByteSearch version is pinned with its sha256 in repository variables (`BYTESEARCH_VERSION`, `BYTESEARCH_SHA256`).
- The workflow needs no other credentials: GTNH-Daily-Builds, DreamAssemblerXXL and the mod repositories are public, and the default `GITHUB_TOKEN` reads them.

### B5.3 Steps
Both modes:
1. Check the inputs for the mode.
2. Download the pinned ByteSearch release jar and verify its sha256; set up Java 26.
3. Download the **current state**: the assets of `releases/latest` (§B5.4): `gtnh.bsindex`, `gtnh.metadata.json` and `gtnh-index.json`. The overrides are the metadata entries with `attributes.override` = `"true"`, and the daily used is in `gtnh-index.json` (`daily`). There's no state before the first `daily` run, and a `release` run then fails, saying a daily run is needed first.

`daily` mode (a **full build**):

4. Platform classes (§B2): restore from the cache, or build and cache them on a miss.
5. Download the daily's **Java 17-26 Prism/MultiMC zip** and manifest zip from the `GTNH-Daily-Builds` release `daily_tag` (`gh release download`), and extract only the mods folders (`unzip ... '*/.minecraft/mods/*'`). These are exactly the pack's jars: the server zips lack client-only mods, and the Java 17-26 variant is the one indexed (the Java 8 zip isn't used).
6. Download `gtnh-assets.json` from DreamAssemblerXXL at `daxxl_sha`. `daily.json` comes from the manifest zip.
7. `python3 make-metadata.py --manifest daily.json --assets gtnh-assets.json --side CLIENT_JAVA9 --run-number <daily_run_number> --out base.metadata.json`.
8. `java -jar bytesearch.jar index --classpath "<mods>/**" --platform <platform> --metadata base.metadata.json --config bytesearch-gtnh.json --out base.bsindex` (`/**` also covers subfolders such as `mods/1.7.10/`).
9. **Carry over newer releases:** the overrides of the state from step 3 whose tag is still newer than the mod's version in `base.metadata.json` (releases made while the daily was being built and tested) are applied (steps 12–14). The others are dropped. With none left, `base.bsindex` and `base.metadata.json` are the result: continue at step 15.

`release` mode (an **incremental build**):

10. Look up the release: `GET repos/<repository>/releases/tags/<tag>`; if it doesn't exist, the run fails. The repository must be in the `GTNewHorizons` org. The mod name is the repository name (DreamAssemblerXXL matches mods to repositories by name). The run **succeeds without publishing** if:
    - the state's `gtnh.metadata.json` has no artifact with that name (the mod isn't in the pack, or not in its `CLIENT_JAVA9` variant), or
    - the tag ends in `-pre`, or
    - the tag isn't newer than that artifact's `version` (the daily's version or an earlier override).

    Versions are compared like DreamAssemblerXXL does (`LegacyVersion` order). Since only newer tags are applied, the result doesn't depend on the order runs execute in, and a failed run can be re-run later.
11. The state's `gtnh.bsindex` and `gtnh.metadata.json` are the base, and the override to apply is this release. If `toolVersion` in the state's `gtnh-index.json` isn't the pinned `BYTESEARCH_VERSION` (ByteSearch was upgraded since), the incremental build would be refused (§A6.4): do a full build instead (daily steps 4–9 with the state's daily inputs), adding this release to the overrides carried over. Only the first run after an upgrade does this.

Applying overrides (both modes):

12. For each override, get its release (`GET repos/GTNewHorizons/<mod>/releases/tags/<tag>`) and pick the main jar with DreamAssemblerXXL's rules (`get_asset` in `daxxl/models/gtnh_version.py`: skip `version.json`, `*.zip`, and jars ending in `dev`, `sources`, `api`, `api2`, `javadoc`, `processor` or `forgePatches`; for tags ending in `-dev`, drop the first `-dev` from asset names before checking). Download it.
13. `python3 make-metadata.py --from base.metadata.json --override <mod>=<tag>:<file> ... --out gtnh.metadata.json` (§B3).
14. **Incremental build** (§A6.4): `java -jar bytesearch.jar update-index --index base.bsindex --new <the override jars> --metadata gtnh.metadata.json --out gtnh.bsindex`. Each jar replaces the artifact with its mod name; the platform classes, the other mods and the reflection APIs come from the base index. A jar the index has no artifact for fails the run (it can't happen after step 10's check, so it means the metadata is wrong).

Publish (both modes):

15. Write the info JSON (`index-info --json gtnh.bsindex`) to `gtnh-index.json` and add the state to it (§B5.4).
16. Publish (§B5.4), then delete older index releases, keeping the newest 5.

A run that fails publishes nothing, so the previous index and state stay current.

### B5.4 Publishing
Each run that builds an index creates a **new release** in ByteSearch-Index, tagged `index-<run_number>-<run_attempt>` and marked **latest**, with four assets: `gtnh.bsindex`, `gtnh-index.json`, `gtnh.metadata.json` (the metadata of the indexed classpath, overrides included) and the `bytesearch-gtnh.json` it was built with (`release` mode copies it from the base release). Its notes name the daily (with a link to the daily run) and list the overrides. Older releases are deleted with `--cleanup-tag`, keeping the newest 5 so PR checks that are still downloading one don't break. A release is never deleted and re-created under the same tag: in between, PR checks would find no index.

`gtnh-index.json` is the info JSON (§A6.4) plus these fields:
```json
{
  "daily": { "tag": "daily-2026-12-22+1234", "runNumber": 1234, "runId": 20123456789,
             "runUrl": "https://github.com/GTNewHorizons/DreamAssemblerXXL/actions/runs/20123456789",
             "daxxlSha": "<commit>" },
  "trigger": { "mode": "release", "repository": "GTNewHorizons/GTNHLib", "tag": "0.6.40" }
}
```
Its `version` is the daily's manifest `config` (e.g. `2.10.0-nightly-2026-12-11`), and the metadata `label` names the daily run and the overrides (e.g. `GTNH daily #1234 + 2 newer releases`), so PR reports say exactly what they were checked against.

### B5.5 Limits
- Only mods already in the daily get newer versions. A mod added to the pack after the daily, or a file the pack takes from a release in another way (such as `forgePatches` jars), only changes at the next daily.
- A release whose `release-tags.yml` failed before the trigger step, or a tag made outside that workflow, is missing until the next daily. Starting `rebuild-index.yml` by hand with its repository and tag adds it.
- The jar selection and version order copy DreamAssemblerXXL's rules (`get_asset`, `LegacyVersion`). If those change there, they must change here too.
- Measure the run time of both modes on the real pack and report it in ByteSearch-Index's `README.md`. A `release` run is on the critical path of PR checks that wait for it (§B6); as an incremental build it should take well under a minute plus setup.

## B6. PR workflows
Modelled on `GTNH-Actions-Workflows/.github/workflows/latest-daily-integration-test.yml` and its template:

1. **PR workflow** `.github/workflows/linkage-check.yml`, self-contained in each mod repository (first in the GTNHLib fork). GitHub can only call reusable workflows from a repository's `.github/workflows/`, so a later reusable version belongs in `GTNH-Actions-Workflows` (`on: workflow_call`) with the shim of item 2:
   - Runs on `workflow_run` completion of **"Build and test"** for `pull_request` events, so it has a token that can post statuses/comments even for fork PRs. It **never checks out or executes PR code**: it only downloads the built jars.
   - Steps:
     1. Find the PR (same lookup as the existing integration-test workflow) and set commit status `LinkageCheck` = pending.
     2. Download artifact `${repository_id}-build-libs` from the triggering run. Choose the main jar: the one without a classifier (exclude `-dev`, `-sources`, `-api`, `-javadoc`, …). If ambiguous, fail with a clear message.
     3. **Baseline (`--old`)**: the base branch's build artifact, cached (see "Baseline caching" below). If none is available, omit `--old` so the version stored in the index (the daily's, or a newer release's, §B5) is used, and say so in the report.
     4. **Wait for pending index builds:** if `rebuild-index.yml` in `GTNewHorizons/ByteSearch-Index` has a run that isn't completed (queued, waiting or in progress; `GET /repos/GTNewHorizons/ByteSearch-Index/actions/workflows/rebuild-index.yml/runs`, keeping runs whose `status` isn't `completed`), poll until they're all done, for at most 20 minutes. A PR that needs a mod release made just before it was built then gets an index that has it (§B5). After the time limit, go on with the latest index and say so in the report.
     5. **Index:** download the assets of `GTNewHorizons/ByteSearch-Index` `releases/latest`: `gtnh.bsindex`, `gtnh-index.json` and `bytesearch-gtnh.json`. They're public release assets, so the default `GITHUB_TOKEN` is enough. Cache them with `actions/cache`, keyed on the release tag. Read `toolVersion` from `gtnh-index.json`, download that ByteSearch release jar (unless pinned) and verify the index `sha256`.
     6. If no usable index was found, or it can't be read: set the commit status to `error` ("ByteSearch index unavailable") and stop. This is an infrastructure problem, not a PR failure.
     7. Run `check-linkage --index gtnh.bsindex --new <pr jar> [--old <base jar>] --config bytesearch-gtnh.json [--config bytesearch.json] --fail-on error` with markdown + json output.
     8. Report (see "Reporting on the PR" below).
   - Settings (workflow `env`; inputs once it's reusable): `BYTESEARCH_VERSION` (optional pin, default: `toolVersion` from the info JSON), `BYTESEARCH_COMMENT` (default true), `BYTESEARCH_MIXINS`, `BYTESEARCH_REFLECTION` and `BYTESEARCH_ANNOTATIONS` (default true), `BYTESEARCH_INDEX_WAIT` (maximum wait of step 4, default 20 minutes), and the ByteSearch-Index / ByteSearch repositories to use. The three flags map to `--mixins`, `--reflection` and `--annotations`.
   - The repository's own `bytesearch.json` is read from the PR's base branch, so a PR can't silence its own findings.
2. **Later, template** for mod repos: a thin `workflow_run` shim calling the reusable workflow in `GTNH-Actions-Workflows`, like the existing integration-test template.

**Baseline caching.** Building or downloading the base artifact on every push is wasteful, so:
- Find the latest successful "Build and test" run on the PR's base branch (push event) and note its `head_sha`.
- Use `actions/cache` with key `bytesearch-base-<repository_id>-<head_sha>`. On a hit, reuse the cached jar; on a miss, download that run's `build-libs` artifact, pick the main jar as in step 2, and save it to the cache.
- `workflow_run` jobs run in the default branch's context, so the cache is shared by every PR of the repository. Subsequent pushes to the same PR (and other PRs on the same base commit) reuse the same baseline without downloading it again. When the base branch moves on, the next run picks up the new base build, which is what the PR will actually be merged into.
- The cache also keeps the baseline available after the base run's artifact expires (as long as the cache entry is used at least once a week, GitHub's eviction rule for unused caches).

**Reporting on the PR.**
- **ERRORs fail the check:** commit status `LinkageCheck` = `failure`, with a description like "2 mods broken: 5 errors, 1 warning".
- **WARNINGs never fail the check and never block merging:** with only warnings, the commit status is `success` with a description like "passed with 3 warnings".
- **PR comment, only while there are ERRORs**, kept short to limit noise in the PR feed: a heading with the counts (`LinkageCheck: ❌ 58 errors, 0 warnings`) and one line naming the checked jar and commit, the index (daily build and number of newer releases), the baseline and the workflow run (where the full report is). On each run the bot first deletes its previous comment (found by the `<!-- bytesearch-report -->` marker), then posts a new one if there are still errors, so a push that still has errors shows up as new in the feed. Once all errors are fixed, the comment is just deleted. Warnings alone never produce a comment.
- Always write the markdown to `$GITHUB_STEP_SUMMARY` and upload the JSON report as an artifact.
- The report header names the index used: the label (daily run and number of newer releases), `config`, a link to the daily workflow run and to the index release, and the mods taken from newer releases (`attributes.override`).

**Staleness:** a PR is checked against the latest index: the latest successful daily plus every mod release since then (§B5). Releases are added within minutes, and step 4 waits for pending index builds, so a PR that uses another mod's methods released just before can be checked as soon as it builds. The exceptions are in §B5.5. The report shows which index was used, and re-running the check picks up a newer one.

**Local usage for GTNH developers** (in `integrations/gtnh/README.md`):
```
# with the latest index release of GTNewHorizons/ByteSearch-Index
gh release download -R GTNewHorizons/ByteSearch-Index -p 'gtnh.bsindex' -p 'bytesearch-gtnh.json'
java -jar bytesearch.jar check-linkage --index gtnh.bsindex --config bytesearch-gtnh.json --new build/libs/MyMod-1.2.3.jar

# or directly against the mods folder of a local GTNH instance
java -jar bytesearch.jar check-linkage --classpath "<instance>/.minecraft/mods/**" --new build/libs/MyMod-1.2.3.jar
java -jar bytesearch.jar search --classpath "<instance>/.minecraft/mods/**" --refs-to 'gregtech/api/util/GTUtility#*'
```

## B7. GTNH validation
- **Self-consistency:** `check-linkage` with `--old` == `--new` over the daily pack yields zero ERRORs.
- **Real-world incidents** (documented manual procedure): run against historical GTNH cases where a mod release broke another mod. Maintainers will supply examples. The tool must flag them.

---

# Milestones
1. **M1:** Index + resolution engine + `check-linkage` for references (§A4.2), metadata file, text/json output, fixture tests.
2. **M2:** hierarchy checks, outgoing check, `--all` mode, Mixin extraction + Mixin checks, markdown report, config file.
3. **M3:** index file (`index`, reader, `index-info`, info JSON), generic example workflow, README.
4. **M4:** reflection checks (`--reflection`, §A4.6).
5. **M5:** annotation checks (`--annotations`, §A4.11): parameter annotations and annotation defaults in the model and the index file, fixture tests.
6. **M6:** performance pass.
7. **M7:** incremental index builds: the `update-index` command (§A6.4) with its tests (§A9 item 5).
8. **M8:** GTNH integration: in ByteSearch-Index, the platform build, `make-metadata.py`, `bytesearch-gtnh.json` and `rebuild-index.yml` (§B5); the trigger steps in DreamAssemblerXXL's `daily-modpack-build.yml` and in `release-tags.yml`; the PR workflow in the mod repositories (incl. baseline caching and PR comment); the GTNH README in `integrations/gtnh/`.
9. **M9:** `search` and `usages`.

Each milestone ends with passing tests and an updated README.

---

# Decisions (answered)
- **Baseline:** the base branch's build artifact, cached by base commit so subsequent pushes reuse it (§B6).
- **Warnings:** never fail the check or block merging; they're reported in a PR comment and in the commit status description (§B6).
- **Experimental builds:** not checked; only daily builds are used.
- **Pack variant indexed:** the Java 17-26 Prism/MultiMC zip of the daily build (§B5).
- **Index publishing:** as a GitHub release of the dedicated repository `GTNewHorizons/ByteSearch-Index`, a new one for each build, marked latest (§B5.4). Only dailies that passed their tests are indexed.
- **Newer mod releases:** each mod release made through `release-tags.yml` starts an incremental index build (`update-index`, §A6.4) that adds it to the latest index, so PRs using another mod's newly released methods aren't blocked until the next daily (§B5). Index builds run one at a time through a concurrency queue, and their state is kept in the latest release, so no release is lost when several come at once. The cost is an organization secret with Actions: write on ByteSearch-Index only.
