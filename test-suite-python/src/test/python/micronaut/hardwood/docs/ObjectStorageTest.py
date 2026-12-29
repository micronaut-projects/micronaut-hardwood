from contextlib import closing
from typing import Annotated

from jakarta.inject import Inject, Named
from micronaut.context.annotation import Property
from micronaut.hardwood.docs.Person import Person
from micronaut.hardwood.docs.PersonName import PersonName
from micronaut.hardwood.objectstorage import ParquetObjectStorage
from micronaut.hardwood.serde import ParquetMapper
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test


@Property(name="micronaut.object-storage.local.people.enabled", value="true")
@MicronautTest(startApplication=False)
class ObjectStorageTest:
    # tag::inject[]
    parquet: Annotated[ParquetMapper, Inject]
    storage: Annotated[ParquetObjectStorage, Inject, Named("people")]

    # end::inject[]

    @Test
    def test_writes_and_reads_an_object(self) -> None:
        # tag::write[]
        with closing(self.parquet.writer(self.storage.outputFile("2026/people.parquet"), Person)) as people:
            people.write(Person(1, "Ada"))
            people.write(Person(2, "Grace"))
        # end::write[]

        names = []
        # tag::read[]
        with closing(self.parquet.reader(self.storage.inputFile("2026/people.parquet"), PersonName)) as people:
            for person in people:
                names.append(person.name)
        # end::read[]
        assert names == ["Ada", "Grace"]
