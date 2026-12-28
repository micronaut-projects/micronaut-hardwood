package io.micronaut.hardwood.docs

import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDate

@Serdeable
@ParquetSchema("person")
data class Person(
    val id: Long,
    val name: String,
    val hired: LocalDate?,
    val phones: List<String>?
)
