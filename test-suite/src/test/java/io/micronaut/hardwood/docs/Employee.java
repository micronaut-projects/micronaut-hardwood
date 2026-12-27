package io.micronaut.hardwood.docs;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.hardwood.annotation.ParquetSchema;

@ParquetSchema
public record Employee(long id,
                       @JsonProperty("full_name") String fullName,
                       @JsonIgnore String password) {
}
