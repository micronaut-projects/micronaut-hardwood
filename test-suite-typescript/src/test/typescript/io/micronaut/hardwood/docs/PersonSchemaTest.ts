import { HardwoodContext, InputFile, OutputFile } from "java:dev.hardwood";
import { SortingColumn } from "java:dev.hardwood.metadata";
import { ParquetFileReader } from "java:dev.hardwood.reader";
import { ParquetFileWriter } from "java:dev.hardwood.writer";
import { HardwoodWriterConfiguration, ParquetSchemaDefinition } from "java:io.micronaut.hardwood";
import { PersonParquetSchema } from "java:io.micronaut.hardwood.docs";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { LocalDate } from "java:java.time";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { temporaryFile } from "../TemporaryFiles";
import { Person } from "./Person";

@MicronautTest({ startApplication: false })
export class PersonSchemaTest {

    // tag::inject[]
    @Inject private personSchema!: ParquetSchemaDefinition<Person>;
    // end::inject[]

    @Inject private hardwoodContext!: HardwoodContext;
    @Inject private writerConfiguration!: HardwoodWriterConfiguration;

    @Test
    injectsTheGeneratedSchema(): void {
        Assertions.assertEquals(PersonParquetSchema.SCHEMA, this.personSchema.schema());
        Assertions.assertEquals(`\
message person {
  required int64 id;
  required byte_array name (STRING);
  optional int32 hired (DATE);
  optional group phones (LIST) {
    repeated group list {
      required byte_array element (STRING);
    }
  }
}`, this.personSchema.schema().toString().trim());
    }

    @Test
    writesRowsWithTheGeneratedSchema(): void {
        const path = temporaryFile("people.parquet");
        const person = new Person(1, "Ada", LocalDate.of(2026, 1, 5), ["555-0100", "555-0101"]);

        // tag::write[]
        const writer = ParquetFileWriter.create(OutputFile.of(path), PersonParquetSchema.SCHEMA);
        try {
            writer.rowWriter().writeRow(row => {
                row.setLong(PersonParquetSchema.ID, person.id);
                row.setString(PersonParquetSchema.NAME, person.name);
                if (person.hired) {
                    row.setDate(PersonParquetSchema.HIRED, person.hired);
                }
                if (person.phones) {
                    row.setList(PersonParquetSchema.PHONES, phones => person.phones!.forEach(phone => phones.addString(phone)));
                }
            });
        } finally {
            writer.close();
        }
        // end::write[]

        const reader = ParquetFileReader.open(InputFile.of(path));
        try {
            const rows = reader.rowReader();
            Assertions.assertTrue(rows.hasNext());
            rows.next();
            Assertions.assertEquals(1, rows.getLong("id"));
            Assertions.assertEquals("Ada", rows.getString("name"));
            Assertions.assertEquals(LocalDate.of(2026, 1, 5), rows.getDate("hired"));
            Assertions.assertEquals("555-0100,555-0101", Array.from(rows.getList("phones")!.strings()).join());
            Assertions.assertFalse(rows.hasNext());
            rows.close();
        } finally {
            reader.close();
        }
    }

    @Test
    writesRowsWithTheSharedContextAndConfiguration(): void {
        const path = temporaryFile("people.parquet");

        // tag::configure[]
        const config = this.personSchema.configure(this.writerConfiguration.newBuilder())
            .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, SortingColumn.NullOrder.NULLS_LAST))
            .build();
        const file = OutputFile.of(path);
        const writer = ParquetFileWriter.create(file, this.personSchema.schema(), this.hardwoodContext, config);
        try {
            writer.rowWriter().writeRow(row => row
                .setLong(PersonParquetSchema.ID, 1)
                .setString(PersonParquetSchema.NAME, "Ada"));
        } finally {
            writer.close();
        }
        // end::configure[]

        const reader = ParquetFileReader.open(InputFile.of(path), this.hardwoodContext);
        try {
            Assertions.assertEquals(1, reader.getFileMetaData().numRows());
        } finally {
            reader.close();
        }
    }
}
