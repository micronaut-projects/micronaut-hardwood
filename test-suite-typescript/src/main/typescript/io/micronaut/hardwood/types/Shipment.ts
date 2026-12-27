import { ParquetField, ParquetSchema } from "java:io.micronaut.hardwood.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { BigDecimal } from "java:java.math";
import { Duration, LocalTime } from "java:java.time";
import { UUID } from "java:java.util";
import type { bytes, int, long } from "micronaut";

export enum Priority {
    LOW = "low",
    HIGH = "high"
}

export enum Zone {
    INNER = 1,
    OUTER = 2
}

export type Speed = "slow" | "very-fast";

@Serdeable
export class Parcel {
    constructor(readonly weight: number, readonly labels: string[]) {
    }
}

/** Has a property of each type that TypeScript has its own type for, and some of Java. */
@Serdeable
@ParquetSchema
export class Shipment {
    constructor(
        readonly id: UUID,
        readonly priority: Priority,
        readonly speed: Speed,
        readonly zone: Zone,
        readonly parcels: Parcel[],
        readonly counts: Record<string, int>,
        readonly tags: Set<string>,
        readonly shipped: Date,
        @ParquetField({ precision: 12, scale: 2 }) readonly price: BigDecimal,
        @ParquetField({ precision: 20 }) readonly reference: bigint,
        readonly pickup: LocalTime | null = null,
        readonly duration: Duration | null = null,
        readonly distance: long | null = null,
        readonly picture: bytes | null = null,
        readonly fragile: boolean = false
    ) {
    }
}
