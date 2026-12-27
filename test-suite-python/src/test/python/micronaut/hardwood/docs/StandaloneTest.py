from contextlib import closing
from typing import Annotated

from java.nio.file import Path
from micronaut.hardwood.docs.Person import Person
from micronaut.hardwood.serde import ParquetMapper
from org.junit.jupiter.api import Test
from org.junit.jupiter.api.io import TempDir
from micronaut.test.extensions.junit5.annotation import MicronautTest


@MicronautTest(startApplication=False)
class StandaloneTest:
    @Test
    def test_the_default_mapper(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        # tag::default[]
        parquet = ParquetMapper.getDefault()
        with closing(parquet.writer(path, Person)) as people:
            people.write(Person(1, "Ada"))
        # end::default[]

        with closing(parquet.reader(path, Person)) as people:
            assert list(people) == [Person(1, "Ada")]

    @Test
    def test_a_mapper_with_a_configuration(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("people.parquet")
        employees = [Person(1, "Ada"), Person(2, "Grace")]
        # tag::create[]
        configuration = {"micronaut.hardwood.threads": 2}
        with closing(ParquetMapper.create(configuration, "com.example.parquet")) as parquet:
            with closing(parquet.writer(path, Person)) as people:
                people.writeAll(employees)
        # end::create[]

        with closing(ParquetMapper.getDefault().reader(path, Person)) as people:
            assert list(people) == employees
