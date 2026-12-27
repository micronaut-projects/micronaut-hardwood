package io.micronaut.hardwood.docs

import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable

import java.time.LocalDate

@Serdeable
@ParquetSchema("person")
case class Person(
  id: Long,
  name: String,
  hired: Option[LocalDate],
  phones: Option[List[String]]
)
