package io.micronaut.hardwood.docs

import io.micronaut.context.annotation.Property
import io.micronaut.hardwood.objectstorage.ParquetObjectStorage
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Named
import spock.lang.Specification

@Property(name = 'micronaut.object-storage.local.people.enabled', value = 'true')
@MicronautTest(startApplication = false)
class ObjectStorageTest extends Specification {

    // tag::inject[]
    @Inject
    ParquetMapper parquet

    @Inject
    @Named('people')
    ParquetObjectStorage storage

    // end::inject[]

    void "writes and reads an object"() {
        given:
        List<String> names = []

        when:
        // tag::write[]
        try (def people = parquet.writer(storage.outputFile('2026/people.parquet'), Person)) {
            people.write(new Person(1, 'Ada', null, null))
            people.write(new Person(2, 'Grace', null, null))
        }
        // end::write[]

        // tag::read[]
        try (def people = parquet.reader(storage.inputFile('2026/people.parquet'), PersonName)) {
            for (person in people) {
                names << person.name()
            }
        }
        // end::read[]

        then:
        names == ['Ada', 'Grace']
    }
}
