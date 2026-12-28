package io.micronaut.hardwood.docs

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class Employee(
    val id: Long,
    @JsonProperty("full_name") val fullName: String,
    @JsonIgnore val password: String
)
