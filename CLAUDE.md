# ByteSearch

Static bytecode analysis tool for the JVM. **SPEC.md is the full specification and the source of truth.**

## Working rules
- SPEC.md is the source of truth. If it's unclear or seems wrong, ask or propose an edit to SPEC.md. Never silently do something different.
- Part A code (everything under `src/`) must contain nothing specific to Minecraft, Forge or GTNH. Ecosystem specifics belong in Part B / `integrations/gtnh/`.
- The tool must never access the network. Every input is a local path.
- Work one milestone at a time (see "Milestones" in SPEC.md) and stop at the end of each for review.
- A milestone is done only when `./gradlew build` passes, including all tests.
- Don't commit. The user reviews and commits.

## Build and test
- `./gradlew build`: compile (Java 21 toolchain, bytecode for Java 17), run all tests, build the fat jar `build/libs/bytesearch-<version>-all.jar`.
- `./gradlew test --tests 'bytesearch.analysis.InvokeDynamicTest'`: a single test class.
- `BYTESEARCH_UPDATE_GOLDEN=1 ./gradlew test --tests '*CliTest*'`: regenerate `src/test/resources/golden/check-linkage-errors.json` (review the diff).
- Compiler warnings are errors (`-Xlint:all -Werror`).

## Layout (package `bytesearch`)
- `core/load`: jar inputs, artifact loading (nested jars), class parsing, reference extraction (incl. invokedynamic/ConstantDynamic), JDK classes from `jrt:/`.
- `core/model`: artifacts, classes, members, compact references (`RefTable`).
- `core/world`: `ClassIndex` (shared platform + classpath), `World` (ordered lookup), `Trace`.
- `core/resolve`: JVM resolution (`Resolver`), link checks (`LinkChecker`), `ReferenceEvaluator`.
- `metadata`: metadata file. `analysis`: analyses and the `check-linkage-errors` runner. `report`: findings and renderers. `cli`: picocli commands.

## Tests
Fixtures are compiled inside the tests with `javax.tools` (`support/Fixture`, `support/Scenario`); cases javac can't produce are generated with ASM (`support/Asm`). When asserting that something is *not* reported, use `Findings.assertClean`, which also requires zero pre-existing problems: a false positive in both OLD and NEW would otherwise be hidden as pre-existing.
