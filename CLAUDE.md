# ByteSearch

Static bytecode analysis tool for the JVM. **SPEC.md is the full specification and the source of truth.**

## Working rules
- SPEC.md is the source of truth. If it's unclear or seems wrong, ask or propose an edit to SPEC.md. Never silently do something different.
- Part A code (everything under `src/`) must contain nothing specific to Minecraft, Forge or GTNH. Ecosystem specifics belong in Part B / `integrations/gtnh/`. The one exception is the opt-in Forge access transformer support (`--forge-at`, SPEC §A4.11), which lives in `forgeat`.
- The tool must never access the network. Every input is a local path.
- Work one milestone at a time (see "Milestones" in SPEC.md) and stop at the end of each for review.
- A milestone is done only when `./gradlew build` passes, including all tests.
- Don't commit. The user reviews and commits.

## Build and test
- `./gradlew build`: compile (Java 21 toolchain, bytecode for Java 17), run all tests, build the fat jar `build/libs/bytesearch-<version>-all.jar`.
- `./gradlew test --tests 'bytesearch.analysis.InvokeDynamicTest'`: a single test class.
- `BYTESEARCH_UPDATE_GOLDEN=1 ./gradlew test --tests '*CliTest*'`: regenerate the golden files in `src/test/resources/golden/` (review the diff).
- Compiler warnings are errors (`-Xlint:all -Werror`).

## Layout (package `bytesearch`)
- `core/load`: jar inputs, artifact loading (nested jars), class parsing, reference extraction (incl. invokedynamic/ConstantDynamic), JDK classes from `jrt:/`.
- `core/model`: artifacts, classes, members, compact references (`RefTable`).
- `core/world`: `ClassIndex` (shared platform + classpath), `World` (ordered lookup), `Trace`.
- `core/resolve`: JVM resolution (`Resolver`), link checks (`LinkChecker`), `ReferenceEvaluator`.
- `core/resolve` also has `HierarchyChecker` (final classes/methods, unimplemented abstract methods, overrides).
- `core/pattern`: the `owner#member(desc)` pattern syntax shared by the config file and (later) search.
- `mixin`: Mixin metadata from stored annotations (`MixinExtractor`), selectors, `MixinChecker`; the recognised annotations are listed in `MixinAnnotations`.
- `config`: config files and `FindingPolicy` (ignore rules, severity overrides).
- `index`: index files (`IndexFormat` interface, `BinaryIndexFormat` + `SectionCodec` for format version 1), `IndexBuilder` for the `index` command (always a full build). Bump `BinaryIndexFormat.FORMAT_VERSION` on any incompatible change.
- `metadata`: metadata file. `analysis`: one `Analysis` per check (references diff, whole classpath, hierarchy, outgoing, mixins) and the `check-linkage-errors` runner. `report`: findings and the text/markdown/JSON renderers. `cli`: picocli commands.

## Tests
Fixtures are compiled inside the tests with `javax.tools` (`support/Fixture`, `support/Scenario`); cases javac can't produce are generated with ASM (`support/Asm`). `Scenario.run` runs every check a second time with the classpath read from an index file built from it, and requires the same report (index round-trip), so anything an analysis uses must be stored by `SectionCodec`. Mixin fixtures use stub annotations from `support/MixinStubs`. When asserting that something is *not* reported, use `Findings.assertClean`, which also requires zero pre-existing problems: a false positive in both OLD and NEW would otherwise be hidden as pre-existing.
