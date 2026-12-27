package io.micronaut.hardwood.docs

import com.fasterxml.jackson.annotation.{JsonIgnore, JsonProperty}
import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
case class Employee(
  id: Long,
  @JsonProperty("full_name") fullName: String,
  @JsonIgnore password: String
)
