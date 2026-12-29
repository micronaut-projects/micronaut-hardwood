from dataclasses import dataclass
from datetime import datetime
from decimal import Decimal
from typing import Annotated

from dev.hardwood.metadata.LogicalType import TimeUnit
from java.lang import Long
from java.time import Instant
from micronaut.hardwood.annotation import ParquetField, ParquetSchema


@ParquetSchema
@dataclass
class Invoice:
    id: Annotated[Long, ParquetField(fieldId=1, bloomFilter=True)]
    total: Annotated[Decimal, ParquetField(fieldId=2, precision=12, scale=2)]
    payments: list[Annotated[Decimal, ParquetField(precision=12, scale=2)]]
    issued: Annotated[datetime, Instant, ParquetField(unit=TimeUnit.MILLIS)]
    embedding: Annotated[list[float], ParquetField(dimensions=3)]
