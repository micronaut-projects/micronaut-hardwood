from contextlib import closing
from datetime import date
from typing import Annotated

import java
from dev.hardwood import HardwoodContext, InputFile, OutputFile
from dev.hardwood.metadata import SortingColumn
from dev.hardwood.reader import ParquetFileReader
from dev.hardwood.writer import ParquetFileWriter
from jakarta.inject import Inject
from java.nio.file import Path
from micronaut.hardwood import HardwoodWriterConfiguration, ParquetSchemaDefinition
from micronaut.hardwood.docs.Person import Person
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test
from org.junit.jupiter.api.io import TempDir

PersonParquetSchema = java.type("micronaut.hardwood.docs.PersonParquetSchema")


@MicronautTest(startApplication=False)
class PersonSchemaTest:
    # tag::inject[]
    person_schema: Annotated[ParquetSchemaDefinition[Person], Inject]
    # end::inject[]

    hardwood_context: Annotated[HardwoodContext, Inject]
    writer_configuration: Annotated[HardwoodWriterConfiguration, Inject]

    @Test
    def test_injects_the_generated_schema(self) -> None:
        assert self.person_schema.schema() == PersonParquetSchema.SCHEMA
        assert str(self.person_schema.schema()).strip() == """\
message person {
  required int64 id;
  required byte_array name (STRING);
  optional int32 hired (DATE);
  optional group phones (LIST) {
    repeated group list {
      required byte_array element (STRING);
    }
  }
}"""

    @Test
    def test_writes_rows_with_the_generated_schema(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        person = Person(1, "Ada", date(2026, 1, 5), ["555-0100", "555-0101"])

        # tag::write[]
        PersonParquetSchema = java.type("micronaut.hardwood.docs.PersonParquetSchema")

        def write_person(row):
            row.setLong(PersonParquetSchema.ID, person.id)
            row.setString(PersonParquetSchema.NAME, person.name)
            row.setDate(PersonParquetSchema.HIRED, person.hired)
            if person.phones is not None:
                row.setList(PersonParquetSchema.PHONES, lambda phones: [phones.addString(phone) for phone in person.phones])

        with closing(ParquetFileWriter.create(OutputFile.of(path), PersonParquetSchema.SCHEMA)) as writer:
            writer.rowWriter().writeRow(write_person)
        # end::write[]

        with closing(ParquetFileReader.open(InputFile.of(path))) as reader, closing(reader.rowReader()) as rows:
            assert rows.hasNext()
            rows.next()
            assert rows.getLong("id") == 1
            assert rows.getString("name") == "Ada"
            assert rows.getDate("hired") == date(2026, 1, 5)
            assert list(rows.getList("phones").strings()) == ["555-0100", "555-0101"]
            assert not rows.hasNext()

    @Test
    def test_writes_rows_with_the_shared_context_and_configuration(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")

        # tag::configure[]
        config = (
            self.person_schema.configure(self.writer_configuration.newBuilder())
            .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, SortingColumn.NullOrder.NULLS_LAST))
            .build()
        )
        file = OutputFile.of(path)
        with closing(ParquetFileWriter.create(file, self.person_schema.schema(), self.hardwood_context, config)) as writer:
            writer.rowWriter().writeRow(
                lambda row: row.setLong(PersonParquetSchema.ID, 1).setString(PersonParquetSchema.NAME, "Ada")
            )
        # end::configure[]

        with closing(ParquetFileReader.open(InputFile.of(path), self.hardwood_context)) as reader:
            assert reader.getFileMetaData().numRows() == 1
