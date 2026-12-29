from dataclasses import dataclass
from datetime import date

from java.lang import Long
from micronaut.hardwood.annotation import ParquetSchema
from micronaut.serde.annotation import Serdeable


@Serdeable
@ParquetSchema("person")
@dataclass
class Person:
    id: Long
    name: str
    hired: date | None = None
    phones: list[str] | None = None
