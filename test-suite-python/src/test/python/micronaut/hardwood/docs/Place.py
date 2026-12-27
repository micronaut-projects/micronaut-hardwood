from dataclasses import dataclass
from typing import Annotated, Any

from dev.hardwood.row import PqFile
from java.lang import Float
from micronaut.hardwood.annotation import ParquetField, ParquetLogicalType, ParquetSchema
from micronaut.serde.annotation import Serdeable


@Serdeable
@ParquetSchema
@dataclass
class Place:
    name: str
    location: Annotated[bytes, ParquetField(logicalType=ParquetLogicalType.GEOMETRY)]
    details: Annotated[dict[str, Any], ParquetField(logicalType=ParquetLogicalType.JSON)]
    embedding: Annotated[list[Annotated[Float, ParquetField(logicalType=ParquetLogicalType.FLOAT16)]], ParquetField(dimensions=3)]
    photo: PqFile
