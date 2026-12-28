package io.micronaut.hardwood.docs

import dev.hardwood.HardwoodContext
import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import dev.hardwood.metadata.SortingColumn
import dev.hardwood.metadata.SortingColumn.NullOrder
import dev.hardwood.reader.ParquetFileReader
import dev.hardwood.writer.ParquetFileWriter
import io.micronaut.core.type.Argument
import io.micronaut.hardwood.HardwoodWriterConfiguration
import io.micronaut.hardwood.ParquetSchemaDefinition
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path
import java.time.LocalDate

@MicronautTest(startApplication = false)
class PersonSchemaTest extends Specification {

    // tag::inject[]
    @Inject
    ParquetSchemaDefinition<Person> personSchema
    // end::inject[]

    @Inject
    HardwoodContext hardwoodContext

    @Inject
    HardwoodWriterConfiguration writerConfiguration

    @TempDir
    Path directory

    void "injects the generated schema"() {
        expect:
        personSchema.type() == Argument.of(Person)
        personSchema.schema().is(PersonParquetSchema.SCHEMA)
        personSchema.schema().toString().strip() == '''
            message person {
              required int64 id;
              required byte_array name (STRING);
              optional int32 hired (DATE);
              optional group phones (LIST) {
                repeated group list {
                  required byte_array element (STRING);
                }
              }
            }
            '''.stripIndent().strip()
    }

    void "writes rows with the generated schema"() {
        given:
        Path path = directory.resolve('people.parquet')

        when:
        write(path, new Person(1, 'Ada', LocalDate.of(2026, 1, 5), ['555-0100', '555-0101']))

        then:
        try (def reader = ParquetFileReader.open(InputFile.of(path)); def rows = reader.rowReader()) {
            assert rows.hasNext()
            rows.next()
            assert rows.getLong('id') == 1
            assert rows.getString('name') == 'Ada'
            assert rows.getDate('hired') == LocalDate.of(2026, 1, 5)
            assert rows.getList('phones').strings() == ['555-0100', '555-0101']
            assert !rows.hasNext()
        }
    }

    void "writes no value for a property that is null"() {
        given:
        Path path = directory.resolve('people.parquet')

        when:
        write(path, new Person(1, 'Ada', null, null))

        then:
        try (def reader = ParquetFileReader.open(InputFile.of(path)); def rows = reader.rowReader()) {
            rows.next()
            assert rows.isNull('hired')
            assert rows.isNull('phones')
        }
    }

    private void write(Path path, Person person) {
        // tag::write[]
        def schema = PersonParquetSchema.SCHEMA
        try (def writer = ParquetFileWriter.create(OutputFile.of(path), schema)) {
            def rows = writer.rowWriter()
            rows.writeRow { row ->
                row.setLong(PersonParquetSchema.ID, person.id())
                    .setString(PersonParquetSchema.NAME, person.name())
                    .setDate(PersonParquetSchema.HIRED, person.hired())
                if (person.phones() != null) {
                    row.setList(PersonParquetSchema.PHONES) { phones -> person.phones().each { phones.addString(it) } }
                }
            }
        }
        // end::write[]
    }

    void "writes rows with the shared context and configuration"() {
        given:
        Path path = directory.resolve('people.parquet')

        when:
        // tag::configure[]
        def config = personSchema.configure(writerConfiguration.newBuilder())
            .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, NullOrder.NULLS_LAST))
            .build()
        try (def writer = ParquetFileWriter.create(OutputFile.of(path), personSchema.schema(), hardwoodContext, config)) {
            writer.rowWriter().writeRow { row -> row.setLong(PersonParquetSchema.ID, 1).setString(PersonParquetSchema.NAME, 'Ada') }
        }
        // end::configure[]

        then:
        try (def reader = ParquetFileReader.open(InputFile.of(path), hardwoodContext)) {
            assert reader.fileMetaData.numRows() == 1
        }
    }
}
