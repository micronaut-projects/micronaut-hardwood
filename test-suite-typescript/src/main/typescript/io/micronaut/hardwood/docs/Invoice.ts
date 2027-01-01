import { LogicalType } from "java:dev.hardwood.metadata";
import { Introspected } from "java:io.micronaut.core.annotation";
import { ParquetField, ParquetSchema } from "java:io.micronaut.hardwood.annotation";
import { BigDecimal } from "java:java.math";
import { Instant } from "java:java.time";
import type { long } from "micronaut";

@Introspected
@ParquetSchema
export class Invoice {
    constructor(
        @ParquetField({ fieldId: 1, bloomFilter: true }) readonly id: long,
        @ParquetField({ fieldId: 2, precision: 12, scale: 2 }) readonly total: BigDecimal,
        @ParquetField({ unit: LogicalType.TimeUnit.MILLIS }) readonly issued: Instant,
        @ParquetField({ dimensions: 3 }) readonly embedding: number[]
    ) {
    }
}
