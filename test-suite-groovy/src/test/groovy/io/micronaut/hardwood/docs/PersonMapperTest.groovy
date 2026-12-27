package io.micronaut.hardwood.docs

import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import dev.hardwood.reader.FilterPredicate
import dev.hardwood.writer.RowWriteResult
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.hardwood.serde.ParquetReadOptions
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path
import java.time.LocalDate

@MicronautTest(startApplication = false)
class PersonMapperTest extends Specification {

    // tag::inject[]
    @Inject
    ParquetMapper parquet

    // end::inject[]

    @TempDir
    Path directory

    void "writes and reads records"() {
        given:
        Path path = directory.resolve('people.parquet')
        List<String> names = []

        when:
        // tag::write[]
        try (def people = parquet.writer(OutputFile.of(path), Person)) {
            people.write(new Person(1, 'Ada', LocalDate.of(2026, 1, 5), ['555-0100', '555-0101']))
            people.write(new Person(2, 'Grace', null, null))
        }
        // end::write[]

        // tag::read[]
        try (def people = parquet.reader(InputFile.of(path), Person)) {
            for (person in people) {
                names << person.name()
            }
        }
        // end::read[]

        then:
        names == ['Ada', 'Grace']
    }

    void "writes all records or none"() {
        given:
        Path path = directory.resolve('people.parquet')
        List<Person> employees = [new Person(1, 'Ada', null, null), new Person(2, 'Grace', null, null)]
        List<String> names = []

        when:
        // tag::writeAll[]
        try (def people = parquet.writer(OutputFile.of(path), Person)) {
            people.writeAll(employees)
        }
        // end::writeAll[]

        // tag::stream[]
        try (def people = parquet.reader(InputFile.of(path), PersonName)) {
            names = people.stream().map(person -> person.name()).sorted().toList()
        }
        // end::stream[]

        then:
        names == ['Ada', 'Grace']
    }

    void "reads several files"() {
        given:
        Path january = directory.resolve('january.parquet')
        Path february = directory.resolve('february.parquet')
        List<String> names = []
        try (def people = parquet.writer(january, Person)) {
            people.write(new Person(1, 'Ada', LocalDate.of(2026, 1, 5), null))
            people.write(new Person(2, 'Grace', LocalDate.of(2026, 1, 20), null))
        }
        try (def people = parquet.writer(february, Person)) {
            people.write(new Person(3, 'Alan', LocalDate.of(2026, 2, 2), null))
        }

        when:
        // tag::files[]
        def files = InputFile.ofPaths(january, february)
        def options = ParquetReadOptions.builder()
            .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, LocalDate.of(2026, 1, 15)))
            .build()
        try (def people = parquet.reader(files, PersonName, options)) {
            names = people.collect { it.name() }
        }
        // end::files[]

        then:
        names == ['Grace', 'Alan']
    }

    void "leaves out a record that does not fit"() {
        given:
        Path path = directory.resolve('people.parquet')
        List<Person> employees = [new Person(1, 'Ada', null, null), new Person(2, null, null, null)]
        List<String> problems = []

        when:
        // tag::tryWrite[]
        try (def people = parquet.writer(OutputFile.of(path), Person)) {
            for (person in employees) {
                def result = people.tryWrite(person)
                if (result instanceof RowWriteResult.Rejected) {
                    problems << "${person.id()}: ${result.fieldPath()}".toString()
                }
            }
        }
        // end::tryWrite[]

        then:
        problems == ['2: name']
        try (def people = parquet.reader(InputFile.of(path), Person)) {
            assert people.stream().toList() == employees.take(1)
        }
    }
}
