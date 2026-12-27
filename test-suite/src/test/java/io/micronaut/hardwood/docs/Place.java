package io.micronaut.hardwood.docs;

import dev.hardwood.row.PqFile;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetLogicalType;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.annotation.Serdeable;

import java.util.Map;

@Serdeable
@ParquetSchema
public record Place(String name,
                    @ParquetField(logicalType = ParquetLogicalType.GEOMETRY) byte[] location,
                    @ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object> details,
                    @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 3) float[] embedding,
                    PqFile photo) {
}
