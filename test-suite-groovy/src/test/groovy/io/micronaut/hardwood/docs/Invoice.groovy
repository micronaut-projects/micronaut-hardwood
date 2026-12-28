package io.micronaut.hardwood.docs

import dev.hardwood.metadata.LogicalType.TimeUnit
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetSchema

import java.time.Instant

@ParquetSchema
record Invoice(@ParquetField(fieldId = 1, bloomFilter = true) long id,
               @ParquetField(fieldId = 2, precision = 12, scale = 2) BigDecimal total,
               List<@ParquetField(precision = 12, scale = 2) BigDecimal> payments,
               @ParquetField(unit = TimeUnit.MILLIS) Instant issued,
               @ParquetField(dimensions = 3) float[] embedding) {
}
