package io.micronaut.hardwood.docs

import io.micronaut.hardwood.serde.ParquetMapper
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path

class StandaloneTest extends Specification {

    @TempDir
    Path directory

    void "the default mapper"() {
        given:
        Path path = directory.resolve('people.parquet')

        when:
        // tag::default[]
        def parquet = ParquetMapper.getDefault()
        try (def people = parquet.writer(path, Person)) {
            people.write(new Person(1, 'Ada', null, null))
        }
        // end::default[]

        then:
        parquet.reader(path, Person).withCloseable { it.toList() } == [new Person(1, 'Ada', null, null)]
    }

    void "a mapper with a configuration"() {
        given:
        Path path = directory.resolve('people.parquet')
        def employees = [new Person(1, 'Ada', null, null), new Person(2, 'Grace', null, null)]

        when:
        // tag::create[]
        def configuration = ['micronaut.hardwood.threads': 2]
        try (def parquet = ParquetMapper.create(configuration, 'com.example.parquet')
             def people = parquet.writer(path, Person)) {
            people.writeAll(employees)
        }
        // end::create[]

        then:
        ParquetMapper.getDefault().reader(path, Person).withCloseable { it.toList() } == employees
    }
}
