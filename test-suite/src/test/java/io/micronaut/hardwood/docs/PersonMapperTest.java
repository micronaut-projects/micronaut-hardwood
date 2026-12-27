package io.micronaut.hardwood.docs;

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.reader.FilterPredicate;
import dev.hardwood.writer.RowWriteResult;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetReadOptions;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest(startApplication = false)
class PersonMapperTest {

    // tag::inject[]
    @Inject
    ParquetMapper parquet;

    // end::inject[]

    @Test
    void writesAndReadsRecords(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        // tag::write[]
        try (ParquetRecordWriter<Person> people = parquet.writer(OutputFile.of(path), Person.class)) {
            people.write(new Person(1, "Ada", LocalDate.of(2026, 1, 5), List.of("555-0100", "555-0101")));
            people.write(new Person(2, "Grace", null, null));
        }
        // end::write[]

        List<String> names = new ArrayList<>();
        // tag::read[]
        try (ParquetRecordReader<Person> people = parquet.reader(InputFile.of(path), Person.class)) {
            for (Person person : people) {
                names.add(person.name());
            }
        }
        // end::read[]
        assertEquals(List.of("Ada", "Grace"), names);
    }

    @Test
    void writesAllRecordsOrNone(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        List<Person> employees = List.of(new Person(1, "Ada", null, null), new Person(2, "Grace", null, null));
        // tag::writeAll[]
        try (ParquetRecordWriter<Person> people = parquet.writer(OutputFile.of(path), Person.class)) {
            people.writeAll(employees);
        }
        // end::writeAll[]

        List<String> names;
        // tag::stream[]
        try (ParquetRecordReader<PersonName> people = parquet.reader(InputFile.of(path), PersonName.class)) {
            names = people.stream().map(PersonName::name).sorted().toList();
        }
        // end::stream[]
        assertEquals(List.of("Ada", "Grace"), names);
    }

    @Test
    void readsSeveralFiles(@TempDir Path directory) throws IOException {
        Path january = directory.resolve("january.parquet");
        Path february = directory.resolve("february.parquet");
        try (ParquetRecordWriter<Person> people = parquet.writer(january, Person.class)) {
            people.write(new Person(1, "Ada", LocalDate.of(2026, 1, 5), null));
            people.write(new Person(2, "Grace", LocalDate.of(2026, 1, 20), null));
        }
        try (ParquetRecordWriter<Person> people = parquet.writer(february, Person.class)) {
            people.write(new Person(3, "Alan", LocalDate.of(2026, 2, 2), null));
        }

        List<String> names;
        // tag::files[]
        List<InputFile> files = InputFile.ofPaths(january, february);
        ParquetReadOptions options = ParquetReadOptions.builder()
            .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, LocalDate.of(2026, 1, 15)))
            .build();
        try (ParquetRecordReader<PersonName> people = parquet.reader(files, PersonName.class, options)) {
            names = people.stream().map(PersonName::name).toList();
        }
        // end::files[]
        assertEquals(List.of("Grace", "Alan"), names);
    }

    @Test
    void leavesOutARecordThatDoesNotFit(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        List<Person> employees = List.of(new Person(1, "Ada", null, null), new Person(2, null, null, null));
        List<String> problems = new ArrayList<>();
        // tag::tryWrite[]
        try (ParquetRecordWriter<Person> people = parquet.writer(OutputFile.of(path), Person.class)) {
            for (Person person : employees) {
                if (people.tryWrite(person) instanceof RowWriteResult.Rejected rejected) {
                    problems.add(person.id() + ": " + rejected.fieldPath());
                }
            }
        }
        // end::tryWrite[]

        assertEquals(List.of("2: name"), problems);
        try (ParquetRecordReader<Person> people = parquet.reader(InputFile.of(path), Person.class)) {
            assertEquals(employees.subList(0, 1), people.stream().toList());
        }
    }
}
