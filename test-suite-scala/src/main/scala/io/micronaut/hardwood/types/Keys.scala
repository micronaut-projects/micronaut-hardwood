package io.micronaut.hardwood.types

import io.micronaut.hardwood.annotation.{ParquetField, ParquetLogicalType, ParquetSchema}
import io.micronaut.serde.annotation.Serdeable

import java.util.UUID

/** Has a document as text. */
@Serdeable
@ParquetSchema
case class DocumentText(@ParquetField(logicalType = ParquetLogicalType.JSON) value: String)

/** Has a map with text as keys. */
@Serdeable
@ParquetSchema
case class TextKeys(value: Map[String, String])

@Serdeable
case class NumberKeys(value: Map[Int, String])

@Serdeable
case class RealKeys(value: Map[Double, String])

@Serdeable
case class FloatKeys(value: Map[Float, String])

@Serdeable
case class IdKeys(value: Map[UUID, String])
