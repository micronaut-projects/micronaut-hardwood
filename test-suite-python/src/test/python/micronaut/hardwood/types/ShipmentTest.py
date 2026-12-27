from contextlib import closing
from datetime import datetime, time, timedelta, timezone
from decimal import Decimal
from typing import Annotated
from uuid import UUID

import java
from dev.hardwood import InputFile, OutputFile
from jakarta.inject import Inject
from java.nio.file import Path
from micronaut.hardwood.serde import ParquetMapper
from micronaut.hardwood.types.Shipment import Parcel, Priority, Shipment
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test
from org.junit.jupiter.api.io import TempDir


@MicronautTest(startApplication=False)
class ShipmentTest:
    parquet: Annotated[ParquetMapper, Inject]

    @Test
    def test_maps_the_types_of_python(self) -> None:
        schema = java.type("micronaut.hardwood.types.ShipmentParquetSchema").SCHEMA
        assert str(schema).strip() == """\
message shipment {
  required fixed_len_byte_array id (UUID);
  required byte_array priority (ENUM);
  required group parcels (LIST) {
    repeated group list {
      required group element {
        required double weight;
        required group labels (LIST) {
          repeated group list {
            required byte_array element (STRING);
          }
        }
      }
    }
  }
  required group counts (MAP) {
    repeated group key_value {
      required byte_array key (STRING);
      required int32 value;
    }
  }
  required int64 shipped (TIMESTAMP(MICROS, UTC));
  required int64 price (DECIMAL(12, 2));
  optional int64 pickup (TIME(MICROS, local));
  optional int64 duration;
  optional int64 distance;
  required boolean fragile;
}"""

    @Test
    def test_writes_and_reads_the_types_of_python(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("shipments.parquet")
        shipments = [
            Shipment(
                UUID("f81d4fae-7dec-11d0-a765-00a0c91e6bf6"),
                Priority.HIGH,
                [Parcel(1.5, ["fragile", "blue"]), Parcel(1.0, [])],
                {"boxes": 2},
                datetime(2026, 1, 5, 12, 30, tzinfo=timezone.utc),
                Decimal("10.25"),
                time(8, 15),
                timedelta(hours=3),
                5_000_000_000,
                True,
            ),
            Shipment(
                UUID("f81d4fae-7dec-11d0-a765-00a0c91e6bf7"),
                Priority.LOW,
                [],
                {},
                datetime(2026, 1, 6, tzinfo=timezone.utc),
                Decimal("0.50"),
            ),
        ]
        with closing(self.parquet.writer(OutputFile.of(path), Shipment)) as writer:
            writer.writeAll(shipments)
        with closing(self.parquet.reader(InputFile.of(path), Shipment)) as reader:
            assert list(reader) == shipments
