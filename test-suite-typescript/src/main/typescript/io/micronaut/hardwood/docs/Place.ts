import { PqFile } from "java:dev.hardwood.row";
import { ParquetField, ParquetLogicalType, ParquetSchema } from "java:io.micronaut.hardwood.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { Float } from "java:java.lang";
import type { bytes } from "micronaut";

@Serdeable
@ParquetSchema
export class Place {
    constructor(
        readonly name: string,
        @ParquetField({ logicalType: ParquetLogicalType.GEOMETRY }) readonly location: bytes,
        @ParquetField({ logicalType: ParquetLogicalType.JSON }) readonly details: Record<string, unknown>,
        @ParquetField({ logicalType: ParquetLogicalType.FLOAT16 }) readonly rating: Float,
        readonly photo: PqFile
    ) {
    }
}
