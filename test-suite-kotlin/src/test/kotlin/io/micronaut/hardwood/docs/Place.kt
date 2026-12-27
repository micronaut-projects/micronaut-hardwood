package io.micronaut.hardwood.docs

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetLogicalType
import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@ParquetSchema
class Place(
    val name: String,
    @ParquetField(logicalType = ParquetLogicalType.GEOMETRY) val location: ByteArray,
    @ParquetField(logicalType = ParquetLogicalType.JSON) val details: Map<String, Any>,
    @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 3) val embedding: FloatArray,
    val photo: PqFile
)
