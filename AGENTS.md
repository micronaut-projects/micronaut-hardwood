# Repository Guidance

Micronaut Hardwood reads and writes [Apache Parquet](https://parquet.apache.org) files with [Hardwood](https://hardwood.dev). Keep this file short and update it when the repository layout changes.

## Repository Shape

- `hardwood/` is the `micronaut-hardwood` module: the annotations, the `ParquetSchemaDefinition` contract that generated schemas implement, and the configuration under `micronaut.hardwood` with the `HardwoodContext` that all files share.
- `hardwood-processor/` is `micronaut-hardwood-processor`: `ParquetSchemaVisitor` finds `@ParquetSchema` types, `ColumnResolver` turns their properties into a `ColumnType` tree, and `ParquetSchemaSourceGen` writes that tree as a `FileSchema.builder(...)` chain with Micronaut SourceGen.
- `hardwood-serde/` is `micronaut-hardwood-serde`: `ParquetEncoder` and `ParquetDecoder` are the Micronaut Serialization encoder and decoder for Hardwood's rows, and `ParquetSerdeRegistry` has the serializers they are used with. `Documents` converts the columns of the types `JSON` and `VARIANT` to trees and back. `ParquetMapper` is the public API on top of them, and `StandaloneParquetMapper` gives it a context of its own for code that has none. The registry is not a bean, so other formats are not affected.
- `hardwood-object-storage/` is `micronaut-hardwood-object-storage`: `ParquetObjectStorage` gives Hardwood the files in a bucket of Micronaut Object Storage. `ObjectStorageInputFile` requests one range of the object at a time, with the ETag from when the file was opened. `ObjectStorageOutputFile` uploads a temporary file when it is closed.
- `benchmarks/` compares the encoder and decoder with rows written and read by hand: `./gradlew :micronaut-benchmarks:jmh`.
- `hardwood-bom/` is the BOM. It manages the `dev.hardwood` artifacts but not the compression libraries Hardwood uses, because other modules use those too.
- `test-suite/`, `test-suite-kotlin/`, `test-suite-groovy/`, `test-suite-scala/` and `test-suite-python/` compile the guide's examples in a normal build. The guide includes their sources as snippets, one tab for each language, so an example needs all five. The Groovy, Scala and Python suites use Micronaut 5.3: older versions do not compile generated sources in a Groovy build, and the support for the other two needs it.
- Python tests only run with `./gradlew :test-suite-python:check -Ppython-ci`. In Scala the example types are in `src/main/scala`, because Scala code cannot refer to a class that is generated from the same sources; their snippets need `source-scala="main"`.
- `test-suite-graal/` writes and reads a file with columns of most kinds. `./gradlew :test-suite-graal:nativeTest` runs it in a native image and needs GraalVM. It also runs `ExactMetadataCheck` in a second image, which fails for everything that `HardwoodFeature` does not register.
- `buildSrc/src/main/groovy/io.micronaut.build.internal.hardwood-*.gradle` holds the convention plugins.
- `.agents/skills/` is shared agent guidance synced from micronaut-project-template.

## Design Rules

- Columns are the properties Micronaut Serialization writes, under the names it writes them. The encoder looks columns up by those names, so resolve names and ignored properties from `SerdeConfig` and never from the property alone.
- A type without a Parquet representation is a compile error that names the property, never a runtime failure.
- The settings an application chooses for its JSON must not change a Parquet file, because its schema is fixed at compile time. `ParquetConfiguration` pins every setting that could.
- Hardwood opens nested values only inside a lambda, so `ParquetEncoder` records them and replays them there. Let what Hardwood throws reach it unchanged: it recognizes a rejected record by its own exception.
- Files are read by their own schema, not by the one generated for the type, so that a file with other columns can be read. `PropertyNames` tells from the metadata of a type which columns to read, without running its deserializer, and `RequiredColumns` refuses a file without one that a constructor needs. A number is never read as a smaller type.
- Generated code must work with the Java, Kotlin and bytecode generators of the SourceGen version in the catalog. The Scala and Python compilers contain an older SourceGen that takes precedence, so the processor can only use what both versions have. Build schemas in a static method, not in a static initializer, and write lambdas with an expression body for Kotlin and Python only; see the comments in `ParquetSchemaSourceGen` and `ParquetSchemaVisitor`.

## Contributing Guidelines

- Before opening or updating a pull request, read this repository's `CONTRIBUTING.md` and follow every repo-specific PR requirement it names.
- Write pull request descriptions in the sections of `.github/PULL_REQUEST_TEMPLATE.md` (What changed, Why, How to test, Screenshots when visible, Checklist), a few sentences or bullets each, and delete sections that do not apply. Do not add tool footers or banners such as "Generated with ...".
- Fill in every row of the pull request template's "Review declaration" table (AI use, AI tool, risk tier, API or behaviour change), keeping exactly one value per row. Agents declare AI use `agent-generated`, or `assisted` when a person wrote the change. Tier definitions are in `MAINTAINING.md` under "Risk tiers and AI disclosure".
- Treat contributor-checklist items as handoff requirements. If a requirement is not applicable, state that explicitly in the PR description or handoff note.
- For UI-visible changes, confirm whether screenshots or other visual evidence are required and include them in the PR description; if screenshots cannot be provided, explain why and describe the verification that was performed.

## Documentation

- User guide sources live in `src/main/docs/guide`, with navigation in `src/main/docs/guide/toc.yml`.
- Build guide output with `./gradlew publishGuide` or `./gradlew pG`; build guide plus Javadocs with `./gradlew docs`.
- Release-note behavior is maintained through `.github/release.yml`, `.github/workflows/release.yml`, and the release process documented in `MAINTAINING.md`.

## Verification

- Use `./gradlew check` for general validation.
- Use `./gradlew publishGuide` after guide or `toc.yml` changes.
- Use `./gradlew docs` when API docs or release documentation output matters.
