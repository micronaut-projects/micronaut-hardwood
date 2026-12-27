package io.micronaut.hardwood.docs;

import io.micronaut.context.annotation.Property;
import io.micronaut.hardwood.objectstorage.ParquetObjectStorage;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Property(name = "micronaut.object-storage.local.people.enabled", value = "true")
@MicronautTest(startApplication = false)
class ObjectStorageTest {

    // tag::inject[]
    @Inject
    ParquetMapper parquet;

    @Inject
    @Named("people")
    ParquetObjectStorage storage;

    // end::inject[]

    @Test
    void writesAndReadsAnObject() throws IOException {
        // tag::write[]
        try (ParquetRecordWriter<Person> people = parquet.writer(storage.outputFile("2026/people.parquet"), Person.class)) {
            people.write(new Person(1, "Ada", null, null));
            people.write(new Person(2, "Grace", null, null));
        }
        // end::write[]

        List<String> names = new ArrayList<>();
        // tag::read[]
        try (ParquetRecordReader<PersonName> people = parquet.reader(storage.inputFile("2026/people.parquet"), PersonName.class)) {
            for (PersonName person : people) {
                names.add(person.name());
            }
        }
        // end::read[]
        assertEquals(List.of("Ada", "Grace"), names);
    }
}
