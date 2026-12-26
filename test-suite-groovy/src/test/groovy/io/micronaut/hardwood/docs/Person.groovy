package io.micronaut.hardwood.docs

import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable
import org.jspecify.annotations.Nullable

import java.time.LocalDate

@Serdeable
@ParquetSchema("person")
record Person(long id,
              String name,
              @Nullable LocalDate hired,
              @Nullable List<String> phones) {
}
