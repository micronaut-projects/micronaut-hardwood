from contextlib import closing
from datetime import date
from typing import Annotated

import java
from dev.hardwood import InputFile, OutputFile
from dev.hardwood.reader import FilterPredicate
from dev.hardwood.writer import RowWriteResult
from jakarta.inject import Inject
from java.nio.file import Files, Path
from micronaut.hardwood.docs.Person import Person
from micronaut.hardwood.docs.PersonName import PersonName
from micronaut.hardwood.serde import ParquetMapper, ParquetReadOptions
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test
from org.junit.jupiter.api.io import TempDir


@MicronautTest(startApplication=False)
class PersonMapperTest:
    # tag::inject[]
    parquet: Annotated[ParquetMapper, Inject]

    # end::inject[]

    @Test
    def test_writes_and_reads_records(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        # tag::write[]
        with closing(self.parquet.writer(OutputFile.of(path), Person)) as people:
            people.write(Person(1, "Ada", date(2026, 1, 5), ["555-0100", "555-0101"]))
            people.write(Person(2, "Grace"))
        # end::write[]

        names = []
        # tag::read[]
        with closing(self.parquet.reader(InputFile.of(path), Person)) as people:
            for person in people:
                names.append(person.name)
        # end::read[]
        assert names == ["Ada", "Grace"]

        with closing(self.parquet.reader(InputFile.of(path), Person)) as people:
            assert list(people) == [
                Person(1, "Ada", date(2026, 1, 5), ["555-0100", "555-0101"]),
                Person(2, "Grace"),
            ]

    @Test
    def test_writes_all_records_or_none(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        employees = [Person(1, "Ada"), Person(2, "Grace")]
        # tag::writeAll[]
        with closing(self.parquet.writer(OutputFile.of(path), Person)) as people:
            people.writeAll(employees)
        # end::writeAll[]

        # tag::stream[]
        with closing(self.parquet.reader(InputFile.of(path), PersonName)) as people:
            names = sorted(person.name for person in people)
        # end::stream[]
        assert names == ["Ada", "Grace"]

    @Test
    def test_reads_several_files(self, directory: Annotated[Path, TempDir]) -> None:
        january = directory.resolve("january.parquet")
        february = directory.resolve("february.parquet")
        with closing(self.parquet.writer(january, Person)) as people:
            people.write(Person(1, "Ada", date(2026, 1, 5)))
            people.write(Person(2, "Grace", date(2026, 1, 20)))
        with closing(self.parquet.writer(february, Person)) as people:
            people.write(Person(3, "Alan", date(2026, 2, 2)))

        # tag::files[]
        PersonParquetSchema = java.type("micronaut.hardwood.docs.PersonParquetSchema")
        files = InputFile.ofPaths(january, february)
        options = (
            ParquetReadOptions.builder()
            .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, date(2026, 1, 15)))
            .build()
        )
        with closing(self.parquet.reader(files, PersonName, options)) as people:
            names = [person.name for person in people]
        # end::files[]
        assert names == ["Grace", "Alan"]

    @Test
    def test_leaves_out_a_record_that_does_not_fit(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        employees = [Person(1, "Ada"), Person(2, None)]
        problems = []
        # tag::tryWrite[]
        with closing(self.parquet.writer(OutputFile.of(path), Person)) as people:
            for person in employees:
                result = people.tryWrite(person)
                if isinstance(result, RowWriteResult.Rejected):
                    problems.append(f"{person.id}: {result.fieldPath()}")
        # end::tryWrite[]

        assert problems == ["2: name"]
        with closing(self.parquet.reader(InputFile.of(path), Person)) as people:
            assert list(people) == employees[:1]
