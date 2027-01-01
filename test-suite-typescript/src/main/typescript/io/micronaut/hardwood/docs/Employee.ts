import { JsonIgnore, JsonProperty } from "java:com.fasterxml.jackson.annotation";
import { ParquetSchema } from "java:io.micronaut.hardwood.annotation";
import { Introspected } from "java:io.micronaut.core.annotation";
import type { long } from "micronaut";

@Introspected
@ParquetSchema
export class Employee {
    constructor(
        readonly id: long,
        @JsonProperty("full_name") readonly fullName: string,
        @JsonIgnore readonly password: string
    ) {
    }
}
