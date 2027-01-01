import { InputFile, OutputFile } from "java:dev.hardwood";
import { ParquetMapper } from "java:io.micronaut.hardwood.serde";
import { ShipmentParquetSchema } from "java:io.micronaut.hardwood.types";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { BigDecimal } from "java:java.math";
import { Duration, LocalTime } from "java:java.time";
import { UUID } from "java:java.util";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { temporaryFile } from "../TemporaryFiles";
import { Parcel, Priority, Shipment, Zone } from "./Shipment";

@MicronautTest({ startApplication: false })
export class ShipmentTest {

    @Inject private parquet!: ParquetMapper;

    @Test
    mapsTheTypesOfTypeScript(): void {
        Assertions.assertEquals(`\
message shipment {
  required fixed_len_byte_array id (UUID);
  required byte_array priority (STRING);
  required byte_array speed (STRING);
  required int32 zone;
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
  required group tags (LIST) {
    repeated group list {
      required byte_array element (STRING);
    }
  }
  required int64 shipped (TIMESTAMP(MICROS, UTC));
  required int64 price (DECIMAL(12, 2));
  required fixed_len_byte_array reference (DECIMAL(20, 0));
  optional int64 pickup (TIME(MICROS, local));
  optional int64 duration;
  optional int64 distance;
  optional byte_array picture;
  required boolean fragile;
}`, ShipmentParquetSchema.SCHEMA.toString().trim());
    }

    @Test
    writesAndReadsTheTypesOfTypeScript(): void {
        const path = temporaryFile("shipments.parquet");
        const full = new Shipment(
            UUID.fromString("f81d4fae-7dec-11d0-a765-00a0c91e6bf6"),
            Priority.HIGH,
            "very-fast",
            Zone.INNER,
            [new Parcel(1.5, ["fragile", "blue"]), new Parcel(1, [])],
            { boxes: 2 },
            new Set(["red"]),
            new Date(Date.UTC(2026, 0, 5, 12, 30)),
            new BigDecimal("10.25"),
            12345678901234567890n,
            LocalTime.of(8, 15),
            Duration.ofHours(3),
            5_000_000_000,
            Uint8Array.of(1, 255),
            true);
        const small = new Shipment(
            UUID.fromString("f81d4fae-7dec-11d0-a765-00a0c91e6bf7"),
            Priority.LOW,
            "slow",
            Zone.OUTER,
            [],
            {},
            new Set(),
            new Date(Date.UTC(2026, 0, 6)),
            new BigDecimal("0.50"),
            1n);
        const writer = this.parquet.writer(OutputFile.of(path), Shipment);
        try {
            writer.writeAll([full, small]);
        } finally {
            writer.close();
        }

        const reader = this.parquet.reader(InputFile.of(path), Shipment);
        try {
            const [first, second] = Array.from(reader);
            Assertions.assertEquals(full, first);
            Assertions.assertEquals(small, second);
        } finally {
            reader.close();
        }
    }
}
