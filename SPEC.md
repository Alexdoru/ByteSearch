# ByteSearch — Specification

ByteSearch is a static bytecode analysis tool for the JVM. It loads a set of jars (a **classpath**) into one in-memory index of classes, members, references and (optionally) Mixin metadata, and runs analyses on that index.

It's built for ecosystems where many independently released **artifacts** (jars) run together and call into each other without stable APIs: plugin systems, modpacks, large multi-repo applications. Nothing in the tool is specific to one ecosystem.

The main analysis is **`check-linkage`**: a CI gate that tells a pull request author, *before merge*, that their change to artifact X breaks artifact Y at runtime (`NoSuchMethodError`, `NoSuchFieldError`, `NoClassDefFoundError`, `IncompatibleClassChangeError`, `IllegalAccessError`, `AbstractMethodError`, Mixin apply failures, …).

The architecture must make it easy to add more analyses later.

---

## A1. Goals and non-goals

### Goals
1. Detect, from bytecode alone, **binary incompatibilities newly introduced** by a change to one artifact, against every other artifact on the classpath.
2. Report only breakage **caused by the change** (not pre-existing breakage) so the signal is trustworthy enough to block merges.
3. Optionally understand **Mixins** (SpongePowered Mixin, MixinExtras) that target the changed artifact, since they're a common form of coupling in ecosystems that use them.
4. Also check the reverse direction: references **from** the changed artifact **into** other artifacts that don't resolve against the versions actually on the classpath.
5. Produce reports that are readable in a PR comment and machine-readable (JSON).
6. Run in CI in **under ~2 minutes** and under **~4 GB heap** for a classpath of ~250 jars.
7. Provide a general **index** foundation so new analyses can be added cheaply.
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
  analysis/    check-linkage, future analyses
  index/       index file reader/writer (§A6)
  report/      Finding model, text / markdown / json renderers
  cli/         picocli commands
```
A single Gradle project with packages is fine; split into subprojects only if it helps.

### Repository layout
```
src/...                     the tool
examples/github-actions/    a generic example workflow (§A10)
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

The **metadata file** (`--metadata <file>`, optional) is a ByteSearch-defined JSON format that attaches identity to jars. Ecosystems generate it from their own manifests with a small script:
```json
{
  "label": "My platform",
  "version": "2.10.0",
  "artifacts": [
    {
      "file": "my-plugin-1.4.2.jar",
      "name": "MyPlugin",
      "version": "1.4.2",
      "sourceUrlTemplate": "https://github.com/example/my-plugin/blob/1.4.2/src/main/java/{path}#L{line}",
      "attributes": { "side": "BOTH" }
    }
  ],
  "missing": [
    { "name": "SomePrivatePlugin", "version": "1.0.0", "reason": "private repository" }
  ]
}
```
- Jars are matched to entries by **file name**. Jars without an entry get default identity. Entries without a jar are reported as unmatched (warning), except, for `update-index` (§A6.4), entries whose `name` is an artifact kept from the index file.
- `label`/`version` describe the classpath as a whole and appear in report headers.
- `sourceUrlTemplate` placeholders: `{path}` (package path + source file name, e.g. `com/example/api/Foo.java`), `{line}`, `{class}` (internal name). With no template, reports show no link.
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
   - `String` and primitive constants are ignored.
3. **The call site descriptor:** classes in an `invokedynamic`'s own descriptor are resolved when the call site is linked → TYPE references.
4. **Lambdas and method references** (bootstrap `LambdaMetafactory.metafactory` or `altMetafactory`): the functional interface is the return type of the call site descriptor, its method name is the `invokedynamic`'s name, and its erased signature is bootstrap argument 0. Also produce an **interface method reference** for that name + erased descriptor on the functional interface. If the target artifact renames or changes the abstract method of a functional interface that other artifacts implement with lambdas, the generated lambda class no longer implements it → `AbstractMethodError` at call time (code `LAMBDA_INTERFACE_MISMATCH`). For `altMetafactory`, also cover the extra marker interfaces and bridge method types in its arguments.
   The check: the generated class implements one method named like the call site for the SAM descriptor and each bridge descriptor. It's a mismatch if the SAM no longer resolves as an interface method, or if the functional interface or a marker interface has an abstract method (after default methods and public `Object` methods are taken into account) that isn't one of those.
5. **Runtime error reported:** a broken reference inside a call site fails when that call site is first executed, as `BootstrapMethodError` wrapping the underlying error. Set `expectedRuntimeError` accordingly (e.g. `java.lang.BootstrapMethodError: java.lang.NoSuchMethodError`), and say "via lambda / method reference" or "via invokedynamic bootstrap" in the message so authors can find the code.

These references are stored in the index file like any other (§A6.2), marked with how they were reached.
Descriptor-only type mentions (parameter/return types) are **not** linkage-relevant on their own. Record them, but don't report them in `check-linkage` (the JVM resolves them lazily).

### A3.4 Worlds
A **World** is an ordered set of artifacts used for resolution: `platform` + `jdk` + the classpath. Class lookup by internal name returns the first definition in deterministic order. Duplicate definitions across artifacts must be recorded (exposed by `--show-duplicate`). In `check-linkage`, a class defined in the target artifact wins over copies elsewhere. Exception: `java/**` classes always come from the JDK (the JVM refuses to define them in any other loader).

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
| RESOLVED | RESOLVED, checks pass | ok, or **WARNING** if a field reference now resolves to a different field (see below) |
| RESOLVED | FAILED or link check fails | **ERROR**: newly broken |
| RESOLVED | UNKNOWN | **WARNING**: member no longer found in the artifact; may exist in a platform class that wasn't provided (§A4.7) |
| FAILED/UNKNOWN, or a link check fails | anything | pre-existing, not the PR's fault: counted, listed only with `--show-preexisting` (as INFO findings with `preexisting: true`, which never affect the exit code) |

Consumer classes are all classes of the classpath artifacts outside the target, including copies shadowed by an earlier duplicate; platform and JDK classes are not consumers.

Resolving *every* reference (not just ones whose owner is a target class) is deliberate. It catches references that go through inheritance, e.g. a consumer calling `ConsumerSub.foo()` where `foo` is inherited from a target class. Memoization makes this cheap; only references whose resolution path touches a target class can differ, so an optimization that skips references not touching any class defined in old ∪ new is allowed **if** it's provably equivalent.

**Field shadowing.** Field resolution stops at the first field with the right name and descriptor (§A3.5), so a change can make a reference resolve to a different field without breaking it. This isn't a crash, but the consumer then reads or writes another field than the one it was compiled against, while other code may still use the original.

For a field reference (field instruction or field handle) that resolves and passes the link checks in both worlds, let `F_old` and `F_new` be the resolved fields. If their declaring classes have different names:
- `F_old` is still on the lookup path in NEW, hidden by `F_new` → **WARNING**, code FIELD_SHADOW_GAINED. Example: `Mid extends Base`, the consumer uses `Mid.x`, which resolved to `Base.x`, and the change adds a field `x` of the same type to `Mid`.
- otherwise, `F_new` was already on the lookup path in OLD, hidden by `F_old` → **WARNING**, code FIELD_SHADOW_LOST. Example: both `Mid` and `Base` declare `x`, and the change removes `Mid.x` or changes its type.
- otherwise → ok. This covers a field moved to a superclass, superinterface or subclass: only one of the two fields exists in each world.

The *lookup path* is every class and interface that field resolution would visit from the reference's owner if it didn't stop at the first match.

- The cause doesn't matter: a field added, removed or retyped, or a superclass or superinterface added, removed or reordered.
- Not reported when the NEW reference fails or violates a link check (e.g. STATIC_MISMATCH, ILLEGAL_ACCESS, FINAL_FIELD_WRITE): it only gets that finding.
- Not reported when a class missing from the World prevents finding the hidden field on the path.
- `targetMember` is the field as written in the reference, like the other findings of this section; the message names `F_old` and `F_new`. `targetArtifact` is the artifact declaring `F_new` for FIELD_SHADOW_GAINED and `F_old` for FIELD_SHADOW_LOST. `expectedRuntimeError` is empty.
- Example message: `Field t/Mid.x I now resolves to t/Mid.x I, which hides t/Base.x I`, or for FIELD_SHADOW_LOST `Field t/Mid.x I now resolves to t/Base.x I, which was hidden by t/Mid.x I`.
- **Limitations (v1):**
  - A supertype replaced by an unrelated one that declares the same field isn't reported, since neither field hides the other.
  - Compile-time constants are inlined by javac, so there's no reference to check.
  - Reflective lookups (§A4.6), mixin members (§A4.5) and references from the target's own classes (§A4.4) aren't checked for shadowing.

### A4.3 Hierarchy checks (consumer classes extending/implementing target classes)
For each consumer class `C` whose superclass chain or interfaces include a target class, compare OLD vs NEW and report newly introduced problems:
- Superclass became `final` → **ERROR** (`VerifyError` at class load).
- Superclass became an interface, or an implemented interface became a class → **ERROR** (`IncompatibleClassChangeError`).
- A method `C` overrides became `final` in the target → **ERROR** (`LinkageError`/`VerifyError`).
- `C` is concrete and NEW introduces an abstract method (abstract class method, or interface method without a `default`) that `C` doesn't implement and didn't need to implement in OLD → **ERROR** (`AbstractMethodError` when called).
- `C` is concrete and inherits conflicting default methods in NEW → **ERROR** (`IncompatibleClassChangeError` when called), code DEFAULT_METHOD_CONFLICT. There's a conflict when, for one name and descriptor, two or more maximally-specific superinterface methods (JVMS §5.4.3.3) are non-abstract, and neither `C` nor a superclass declares a non-private, non-static method with that signature.
  - Not a conflict: a subinterface that overrides the conflicting methods, a single default method next to abstract ones, or the same default method inherited through several paths.
  - Abstract classes and interfaces aren't reported themselves, only their concrete subclasses.
  - Not reported when a superclass or superinterface of `C` isn't in the World, since it could settle the conflict.
  - One finding per method. `targetMember` is the conflicting method of the target artifact if there is one, otherwise the first one found; the message names all of them. The same method doesn't also get ABSTRACT_NOT_IMPLEMENTED.
  - **Limitation (v1):** lambdas whose functional interface inherits conflicting default methods aren't checked.
- An inherited method `C` overrides changed its descriptor (so `C`'s method silently stops overriding) → **WARNING** ("override no longer overrides"). This isn't a crash but often a silent bug; it's cheap to detect. Also reported when the overridden method was removed; not reported for methods whose name already has an ABSTRACT_NOT_IMPLEMENTED error (a changed interface method would otherwise give both).
- A method of `C` that overrode nothing in OLD overrides a target method in NEW (JVMS §5.4.5) → **WARNING**, code OVERRIDE_GAINED. This isn't a crash, but calls to the target's method on a `C` now run `C`'s method, which may not have been written for that. The cause doesn't matter: the target method became overridable (package-private or private → protected or public, static → instance), was added to a superclass or interface, or came with a new supertype.
  - Nothing distinguishes an accidental override from a consumer that added the method ahead of time on purpose, so both are reported.
  - Not reported when `C`'s method already overrode another method in OLD, including one of a consumer class or interface. If several consumer classes of one chain declare the method, only the topmost one is therefore reported.
  - Not reported when the OLD lookup reaches a class that isn't in the World before finding an overridden method, since the method may already have overridden something there.
  - Not reported for synthetic methods (e.g. bridges), nor when the method gets FINAL_METHOD_OVERRIDDEN.
  - One finding per method of `C`. `targetMember` is the overridden method in NEW.
  - **Limitation (v1):** a method that already implemented an interface method in OLD and now also overrides a superclass method isn't reported.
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
  - MixinExtras `@Definition`s on the handler method: each `id` must match a reference in at least one of the matched target methods. If it matches none in NEW but did in OLD → **ERROR** (or **WARNING** if `require = 0`), code MIXIN_DEFINITION_TARGET_NOT_FOUND, one finding per `id`.
    - All the values of all the `@Definition`s with the same `id` are alternatives: one match is enough, as in MixinExtras.
    - `method` matches a method call or a method reference (`Foo::bar`), `field` a field read or write, and `type` a `new`, `checkcast`, `instanceof`, array creation, class constant or constructor reference (`Foo::new`) of that type. Arrays are compared by element type.
    - An `id` with a `local` value, a primitive `type` or an unparseable selector is not reported as missing, since it can't be decided.
    - The message names the kind and the definition, e.g. `@Definition "energy": field "Lt/Machine;energy:I" matches no instruction in t/Machine.tick()V`.
    - **Limitations (v1):** `@Expression` is not read. A change that keeps the members but breaks the expression isn't reported, and a definition that no expression needs (unused, or used only by one of several alternative expressions) is reported when its reference disappears.
  - `@Slice`, `@ModifyConstant` constants, `@Local` captures: **out of scope for v1**. Note them as limitations; don't report.
- Selector syntax to support: `name`, `name(desc)ret`, `Lowner;name(desc)ret`, `owner.name`, `<init>`, `<clinit>`, wildcards `*` and `name*`, and the regex form `/regex/`. As in Mixin, whitespace in a selector is ignored, except inside the regex forms. Unparseable selectors → INFO finding, never a crash. The same applies to the `method` and `field` strings of a `@Definition`.
  - As in Mixin, `name*` (also `name+`, `name{n}`) is a quantifier meaning "every overload of `name`", not a prefix wildcard. `name:desc` selects a field; `name=/…/ desc=/…/ owner=/…/` regex parts are supported too.
- Codes: `@Overwrite` target missing is MIXIN_OVERWRITE_TARGET_NOT_FOUND; an unparseable selector is MIXIN_SELECTOR_INVALID (INFO, always reported, never failing). `expectedRuntimeError` names the Mixin exception (`InvalidMixinException`, `InvalidInjectionException`, `InvalidAccessorException`), which is `InvalidInjectionException` for MIXIN_DEFINITION_TARGET_NOT_FOUND; it's empty for soft problems (`require = 0`, `@Pseudo`).
- A member annotated `@Dynamic` (its target is added at runtime, e.g. by another mixin or a transformer) gets no target-not-found finding: MIXIN_SHADOW_TARGET_NOT_FOUND, MIXIN_OVERWRITE_TARGET_NOT_FOUND, MIXIN_ACCESSOR_TARGET_NOT_FOUND, MIXIN_TARGET_METHOD_NOT_FOUND, MIXIN_AT_TARGET_NOT_FOUND and MIXIN_DEFINITION_TARGET_NOT_FOUND are skipped for it. MIXIN_SELECTOR_INVALID is still reported.

With `--mixins`, mixins that the **target artifact itself** contains, applying to other artifacts, are also checked as part of the outgoing check (§A4.4): their target classes and members must exist on the classpath (`@At` targets and `@Definition` members excepted, as above).

### A4.6 Reflection checks (opt-in: `--reflection`)
These checks run **only when `--reflection` is given**. Without it, no `REFLECTION_*` findings are produced.

Code that couples to other artifacts through reflection breaks just as hard, only later. Its findings are **ERRORs**. Only strings that a reflection API call consumes (as a class or member name) are checked; other string constants are not, even if they look like class names.

**Reflection facts.** Within a single method, find the calls to a list of **reflection APIs** whose arguments are constants, using a data-flow analysis of the method body (no interprocedural analysis). Each such call is a **reflection fact**, stored as a REFLECTION reference (§A3.3) with its line:
- the class: `ldc Type`, `Class.forName` of a constant string, or a primitive's `X.TYPE`;
- the member names: a constant `String`, or a constant `String[]` meaning "any of these names";
- when the API takes them and they're constant, the member's types: a `Class[]` of parameter types (`null` counts as none), a `MethodType.methodType(...)` of constants, or a field type `Class`.

A call whose class or names aren't constant gives no fact; non-constant types only leave the descriptor out. Only methods that call a reflection API are analysed, so this costs little. Facts are extracted when jars are read: for an index file, by the `index` command (§A6.2).

The **built-in list contains only JDK APIs**: `Class.forName`, `Class.getField/getDeclaredField/getMethod/getDeclaredMethod/getConstructor/getDeclaredConstructor`, and `MethodHandles.Lookup.findVirtual/findStatic/findSpecial/findGetter/findSetter/findStaticGetter/findStaticSetter/findConstructor`. Ecosystems add their own helper APIs in the config file (`reflectionApis`, §A4.10).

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
In this mode, the outgoing check is part of the reference check (every reference is checked anyway), OVERRIDE_LOST, OVERRIDE_GAINED, FIELD_SHADOW_GAINED and FIELD_SHADOW_LOST have no non-diff form, and a mixin whose target class can't be decided counts as unknown.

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
              ITF_MISMATCH, ILLEGAL_ACCESS, FINAL_FIELD_WRITE,
              FIELD_SHADOW_GAINED, FIELD_SHADOW_LOST (§A4.2),
              ABSTRACT_INSTANTIATION (`new` on an abstract class or interface),
              CLASS_INTERFACE_MISMATCH (superclass is an interface, or
              implemented interface is a class), FINAL_CLASS_EXTENDED,
              FINAL_METHOD_OVERRIDDEN, ABSTRACT_NOT_IMPLEMENTED, DEFAULT_METHOD_CONFLICT,
              OVERRIDE_LOST, OVERRIDE_GAINED,
              MIXIN_TARGET_CLASS_NOT_FOUND, MIXIN_SHADOW_TARGET_NOT_FOUND, MIXIN_TARGET_METHOD_NOT_FOUND,
              MIXIN_AT_TARGET_NOT_FOUND, MIXIN_DEFINITION_TARGET_NOT_FOUND,
              MIXIN_ACCESSOR_TARGET_NOT_FOUND, OUTGOING_UNRESOLVED,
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
Optional, passed with `--config` :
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
- Per member: `@Shadow` (+`prefix`, `aliases`), `@Overwrite`, `@Unique`, `@Dynamic`, `@Accessor`, `@Invoker`, and all injector annotations with their `method`, `target`, `at` (`value`, `target`, `opcode`, `ordinal`, `remap`), `require`, `expect`, `allow`, `remap`. On injector handlers, also every MixinExtras `@Definition` (`id`, `method`, `field`, `type`, `local`, `remap`), written directly or in its container `@Definitions` (javac uses the container when there are several).
- **Refmaps.** Mixin annotations are written with development names; a jar shipped with obfuscated names (e.g. reobfuscated mods) carries a refmap that Mixin uses at runtime to translate them. Read every jar entry whose name ends in `refmap.json` (`mixins.x.refmap.json`, Fabric's `x-refmap.json`): its top-level `"mappings"` object maps a mixin class (internal name) to annotation string → remapped string. A refmap applies to the mixin classes of the jar (nested jar) it's in; when several map the same string, the first one wins. Unreadable refmaps produce a warning.
  - Effective `remap`: `@Mixin.remap` (default `true`); an injector, `@Accessor` or `@Invoker` without an explicit `remap` inherits the `@Mixin`'s, and an `@At` or `@Definition` without one inherits its injector's. An explicit `remap` always wins, so `@Mixin(remap = false)` with `@Inject(remap = true)` is remapped.
  - When `remap` is in effect, these strings are looked up in the refmap (with whitespace removed, as Mixin writes refmap keys) and checked in their remapped form, falling back to the string as written when there's no entry: `@Mixin(targets)` strings, injector `method` selectors, `@At.target`, `@Definition` `method` and `field` strings, and `@Accessor`/`@Invoker` target names (the explicit value or each name derived from the method name; the remapped value is a member selector such as `field_1_a:I`, of which only the name is used). Reports show both forms (`"tick" (remapped to "…")`).
  - Not remapped: `@Shadow` and `@Overwrite` members, which the obfuscation step renames in the mixin's own bytecode, so their names already match.
  - **Limitations (v1):** refmap `"data"` contexts (per-environment mappings) are ignored, only `"mappings"` is used; `@Desc` selectors aren't remapped.
- Annotation package names to recognise: `org.spongepowered.asm.mixin.*`, `org.spongepowered.asm.mixin.injection.*`, `org.spongepowered.asm.mixin.gen.*`, `com.llamalad7.mixinextras.injector.*` (including `v2` and `wrapoperation`), `com.llamalad7.mixinextras.sugar.*`, `com.llamalad7.mixinextras.expression.*` (only `@Definition` is evaluated). Keep the list in one place so it's easy to extend.

---

## A6. Index file

### A6.1 Why
Reading a few hundred jars (several hundred MB) in every CI run is slow and wasteful, and so is providing platform classes to every run. Instead, a classpath can be indexed **once** into a single **index file** (`.bsindex`). CI runs read only that file plus the PR's own jars, and run `check-linkage --index` against it.

Other benefits:
- Platform classes are indexed once into the file, so every CI run gets them for free (§A4.7).
- The file contains the indexed version of every artifact, so "baseline = indexed version" needs no extra input.

### A6.2 Contents
The index file is the serialized index of a World (§A3.4): every classpath artifact plus platform artifacts. It must hold **everything any analysis needs from classpath/consumer artifacts**, and nothing that's only needed from the target's old/new jars (those are always parsed from jars):
- **Header:** `formatVersion` (integer, bumped on any incompatible change), `toolVersion`, creation time, the metadata file's `label` and `version`.
- **Artifacts:** `name`, `version`, `sourceUrlTemplate`, `attributes`, `filename`, `sha256`, origin (outer/nested jar), and the metadata `missing` list so reports can say what wasn't checked.
- **Classes:** name, access, super, interfaces, source file, nest host/members, and every class-level annotation (visible and invisible) with all its values.
- **Members:** fields and methods with name, descriptor and access flags, and every field, method and method parameter annotation (visible and invisible) with all its values. For each method of an annotation interface, whether it has a default (`AnnotationDefault`), and the default value (§A4.11).
- **References** per method: kind, owner, name, desc, opcode, `itf` flag, line numbers. That's also enough to evaluate `@At(INVOKE/FIELD/NEW)` against classpath method bodies for the outgoing mixin check, and `@Definition`s (§A4.5), since matching them only needs those instructions and method handles. Method bodies themselves aren't stored.
- **Annotation data, Mixin data and reflection facts are always stored**, even though their checks are opt-in, so `--annotations`/`--mixins`/`--reflection` work against any index file.
- **Mixin refmap mappings** per artifact (§A5): mixin class → annotation string → remapped string.
- **Reflection facts** extracted per §A4.6, for the **built-in** JDK APIs and for any `reflectionApis` in configs given to the `index` command. They're stored as REFLECTION references of their methods (§A3.3). The header records the `reflectionApis` the index was built with: `check-linkage --reflection --index` with a config whose `reflectionApis` the index doesn't have fails with exit code 2 and says to rebuild the index with that config, since the facts for those APIs aren't in it.

### A6.3 Format
- Compact binary format organized as **one section per artifact**, plus the header and an artifact table of contents (offsets) so an artifact can be loaded or skipped individually. Each section has its own string pool (rather than one per file), so sections are self-contained; strings are interned across artifacts when loaded.
- Compressed with a pure-Java codec (gzip/Deflater by default; no native libraries). The header with the table of contents and each section are deflated separately, so skipping an artifact doesn't mean inflating it. Report the size; budget is roughly **< 150 MB compressed** for ~250 jars.
  - Measured on 248 jars from a Gradle cache (1.3 GB, 265 artifacts with nested jars, 328,802 classes): 135.5 MB, built in 6 s, loaded in 0.9 s (parsing the jars: 3.6 s).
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
{ "formatVersion": 2, "toolVersion": "0.3.0", "sha256": "<of the .bsindex file>",
  "label": "My platform", "version": "2.10.0",
  "created": "...", "artifacts": 248, "missing": ["SomePrivatePlugin"] }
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

## A7. Pattern syntax
Used by the config file (§A4.10): `owner` or `owner#member` or `owner#member(desc)`. The owner is an internal or dotted class name, and `*` (within a segment) and `**` (across packages) are allowed. Example: `com/example/util/Helpers#get*`, `com.example.api.**`.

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
   - abstract method added to a class/interface implemented by a consumer; default method added that no consumer class declares (must **not** be reported)
   - default method added to an interface that conflicts with a default method of another interface of a consumer class, directly and through an abstract superclass; must **not** be reported when the class, a superclass or a subinterface overrides it, or when the other method is abstract
   - override gained: package-private → public with the consumer in another package, method added to a superclass, default method added to an interface; must **not** be reported when the consumer is in the same package (it already overrode the package-private method), when its method already overrode another one, or when the target method is final (FINAL_METHOD_OVERRIDDEN only)
   - field shadow gained: field added to a class between the reference's owner and the declaring class (or to the owner itself), static field hidden by a field added to a superinterface; field shadow lost: hiding field removed, and its type changed; must **not** be reported when the field moved to a superclass or subclass, when the added field has another type, when a consumer class declares its own field with the same name, or when the new field fails a link check (that error only)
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
   - `@Definition` (§A4.5): a removed method call, field access and type use; a method reference that still matches; one `id` with several definitions where one still matches; a `local` definition; refmap remapping and inherited `remap`; `require = 0`; `@Dynamic`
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
```
