import { ParquetSchema } from "java:io.micronaut.hardwood.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { LocalDate } from "java:java.time";
import type { long } from "micronaut";

@Serdeable
@ParquetSchema("person")
export class Person {
    constructor(
        readonly id: long,
        readonly name: string,
        readonly hired: LocalDate | null = null,
        readonly phones: string[] | null = null
    ) {
    }
}
