package io.micronaut.hardwood.docs

import dev.hardwood.metadata.LogicalType.TimeUnit
import io.micronaut.hardwood.annotation.{ParquetField, ParquetSchema}

import java.math.BigDecimal
import java.time.Instant

@ParquetSchema
case class Invoice(
  @ParquetField(fieldId = 1, bloomFilter = true) id: Long,
  @ParquetField(fieldId = 2, precision = 12, scale = 2) total: BigDecimal,
  payments: List[BigDecimal @ParquetField(precision = 12, scale = 2)],
  @ParquetField(unit = TimeUnit.MILLIS) issued: Instant,
  @ParquetField(dimensions = 3) embedding: Array[Float]
)
