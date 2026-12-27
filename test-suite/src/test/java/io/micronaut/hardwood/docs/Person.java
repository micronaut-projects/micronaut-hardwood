package io.micronaut.hardwood.docs;

import io.micronaut.hardwood.annotation.ParquetSchema;
import org.jspecify.annotations.Nullable;

import java.time.LocalDate;
import java.util.List;

@ParquetSchema("person")
public record Person(long id,
                     String name,
                     @Nullable LocalDate hired,
                     @Nullable List<String> phones) {
}
