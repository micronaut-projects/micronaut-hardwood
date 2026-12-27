package io.micronaut.hardwood.docs;

import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetMapper.CloseableParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StandaloneTest {

    @Test
    void theDefaultMapper(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        // tag::default[]
        ParquetMapper parquet = ParquetMapper.getDefault();
        try (ParquetRecordWriter<Person> people = parquet.writer(path, Person.class)) {
            people.write(new Person(1, "Ada", null, null));
        }
        // end::default[]

        List<Person> read;
        try (ParquetRecordReader<Person> people = parquet.reader(path, Person.class)) {
            read = people.stream().toList();
        }
        assertEquals(List.of(new Person(1, "Ada", null, null)), read);
    }

    @Test
    void aMapperWithAConfiguration(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("people.parquet");
        List<Person> employees = List.of(new Person(1, "Ada", null, null), new Person(2, "Grace", null, null));
        // tag::create[]
        Map<String, Object> configuration = Map.of("micronaut.hardwood.threads", 2);
        try (CloseableParquetMapper parquet = ParquetMapper.create(configuration, "com.example.parquet")) {
            try (ParquetRecordWriter<Person> people = parquet.writer(path, Person.class)) {
                people.writeAll(employees);
            }
        }
        // end::create[]

        try (ParquetRecordReader<Person> people = ParquetMapper.getDefault().reader(path, Person.class)) {
            assertEquals(employees, people.stream().toList());
        }
    }
}
