package io.micronaut.hardwood.docs

import dev.hardwood.metadata.LogicalType.TimeUnit
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetSchema
import java.math.BigDecimal
import java.time.Instant

@ParquetSchema
class Invoice(
    @ParquetField(fieldId = 1, bloomFilter = true) val id: Long,
    @ParquetField(fieldId = 2, precision = 12, scale = 2) val total: BigDecimal,
    val payments: List<@ParquetField(precision = 12, scale = 2) BigDecimal>,
    @ParquetField(unit = TimeUnit.MILLIS) val issued: Instant,
    @ParquetField(dimensions = 3) val embedding: FloatArray
)
