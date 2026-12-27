from dataclasses import dataclass
from typing import Annotated

from com.fasterxml.jackson.annotation import JsonIgnore, JsonProperty
from java.lang import Long
from micronaut.hardwood.annotation import ParquetSchema


@ParquetSchema
@dataclass
class Employee:
    id: Long
    fullName: Annotated[str, JsonProperty("full_name")]
    password: Annotated[str, JsonIgnore]
