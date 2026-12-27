from dataclasses import dataclass
from datetime import datetime, time, timedelta
from decimal import Decimal
from enum import Enum
from typing import Annotated
from uuid import UUID

from java.lang import Long
from java.time import Instant
from micronaut.hardwood.annotation import ParquetField, ParquetSchema
from micronaut.serde.annotation import Serdeable


@Serdeable
class Priority(Enum):
    LOW = "LOW"
    HIGH = "HIGH"


@Serdeable
@dataclass
class Parcel:
    weight: float
    labels: list[str]


@Serdeable
@ParquetSchema
@dataclass
class Shipment:
    """Has a property of each type that Python has its own class for."""

    id: UUID
    priority: Priority
    parcels: list[Parcel]
    counts: dict[str, int]
    shipped: Annotated[datetime, Instant]
    price: Annotated[Decimal, ParquetField(precision=12, scale=2)]
    pickup: time | None = None
    duration: timedelta | None = None
    distance: Long | None = None
    fragile: bool = False
