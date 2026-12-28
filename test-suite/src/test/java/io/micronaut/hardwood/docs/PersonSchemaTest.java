package io.micronaut.hardwood.docs;

import dev.hardwood.HardwoodContext;
import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.SortingColumn;
import dev.hardwood.metadata.SortingColumn.NullOrder;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.RowWriter;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.HardwoodWriterConfiguration;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest(startApplication = false)
class PersonSchemaTest {

    // tag::inject[]
    @Inject
    ParquetSchemaDefinition<Person> personSchema;
    // end::inject[]

    @Inject
    HardwoodContext hardwoodContext;

    @Inject
    HardwoodWriterConfiguration writerConfiguration;

    @Test
    void injectsTheGeneratedSchema() {
        assertEquals(Argument.of(Person.class), personSchema.type());
        assertSame(PersonParquetSchema.SCHEMA, personSchema.schema());
        assertEquals("""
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
            """.strip(), personSchema.schema().toString().strip());
    }

    @Test
    void writesRowsWithTheGeneratedSchema(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        write(path, new Person(1, "Ada", LocalDate.of(2026, 1, 5), List.of("555-0100", "555-0101")));

        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path)); RowReader rows = reader.rowReader()) {
            assertTrue(rows.hasNext());
            rows.next();
            assertEquals(1, rows.getLong("id"));
            assertEquals("Ada", rows.getString("name"));
            assertEquals(LocalDate.of(2026, 1, 5), rows.getDate("hired"));
            assertEquals(List.of("555-0100", "555-0101"), rows.getList("phones").strings());
            assertFalse(rows.hasNext());
        }
    }

    @Test
    void writesNoValueForAPropertyThatIsNull(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        write(path, new Person(1, "Ada", null, null));

        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path)); RowReader rows = reader.rowReader()) {
            rows.next();
            assertTrue(rows.isNull("hired"));
            assertTrue(rows.isNull("phones"));
        }
    }

    private static void write(Path path, Person person) throws IOException {
        // tag::write[]
        FileSchema schema = PersonParquetSchema.SCHEMA;
        try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.of(path), schema)) {
            RowWriter rows = writer.rowWriter();
            rows.writeRow(row -> {
                row.setLong(PersonParquetSchema.ID, person.id())
                    .setString(PersonParquetSchema.NAME, person.name())
                    .setDate(PersonParquetSchema.HIRED, person.hired());
                if (person.phones() != null) {
                    row.setList(PersonParquetSchema.PHONES, phones -> person.phones().forEach(phones::addString));
                }
            });
        }
        // end::write[]
    }

    @Test
    void writesRowsWithTheSharedContextAndConfiguration(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");

        // tag::configure[]
        WriterConfig config = personSchema.configure(writerConfiguration.newBuilder())
            .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, NullOrder.NULLS_LAST))
            .build();
        try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.of(path), personSchema.schema(), hardwoodContext, config)) {
            writer.rowWriter().writeRow(row -> row.setLong(PersonParquetSchema.ID, 1).setString(PersonParquetSchema.NAME, "Ada"));
        }
        // end::configure[]

        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path), hardwoodContext)) {
            assertEquals(1, reader.getFileMetaData().numRows());
        }
    }
}
