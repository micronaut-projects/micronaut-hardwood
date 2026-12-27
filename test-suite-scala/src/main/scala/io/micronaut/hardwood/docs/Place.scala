package io.micronaut.hardwood.docs

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.annotation.{ParquetField, ParquetLogicalType, ParquetSchema}
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@ParquetSchema
case class Place(
  name: String,
  @ParquetField(logicalType = ParquetLogicalType.GEOMETRY) location: Array[Byte],
  @ParquetField(logicalType = ParquetLogicalType.JSON) details: Map[String, Any],
  @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 3) embedding: Array[Float],
  photo: PqFile
)
