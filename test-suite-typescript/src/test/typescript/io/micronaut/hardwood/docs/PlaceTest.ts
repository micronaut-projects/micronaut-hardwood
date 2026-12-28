import { InputFile, OutputFile } from "java:dev.hardwood";
import { PqFile } from "java:dev.hardwood.row";
import { PlaceParquetSchema } from "java:io.micronaut.hardwood.docs";
import { ParquetMapper } from "java:io.micronaut.hardwood.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { temporaryFile } from "../TemporaryFiles";
import { Place } from "./Place";

@MicronautTest({ startApplication: false })
export class PlaceTest {

    @Inject private parquet!: ParquetMapper;

    @Test
    logicalTypesAreInTheSchema(): void {
        const types = PlaceParquetSchema.SCHEMA.toString().split("\n").map(line => line.trim());
        Assertions.assertEquals("required byte_array location (GEOMETRY(OGC:CRS84));", types[2]);
        Assertions.assertEquals("required byte_array details (JSON);", types[3]);
        Assertions.assertEquals("required fixed_len_byte_array rating (FLOAT16);", types[4]);
        Assertions.assertEquals("required group photo (FILE) {", types[5]);
    }

    @Test
    writesAndReadsThem(): void {
        const path = temporaryFile("places.parquet");
        const location = point(4.9, 52.4);
        const place = new Place("Library", location, { floors: 3, tags: ["books", "quiet"] },
            4.5, PqFile.external("s3://photos/library.png"));
        const writer = this.parquet.writer(OutputFile.of(path), Place);
        try {
            writer.write(place);
        } finally {
            writer.close();
        }

        const reader = this.parquet.reader(InputFile.of(path), Place);
        try {
            const [read] = Array.from(reader);
            // The bytes of Java are signed
            Assertions.assertEquals(location.join(), Uint8Array.from(read.location).join());
            Assertions.assertEquals(JSON.stringify(place.details), JSON.stringify(read.details));
            Assertions.assertEquals(place.rating, read.rating);
            Assertions.assertEquals(place.photo, read.photo);
        } finally {
            reader.close();
        }
    }
}

/** A point in the binary format for shapes (WKB): the byte order, the type and the coordinates. */
function point(longitude: number, latitude: number): Uint8Array {
    const view = new DataView(new ArrayBuffer(21));
    view.setUint8(0, 1);
    view.setUint32(1, 1, true);
    view.setFloat64(5, longitude, true);
    view.setFloat64(13, latitude, true);
    return new Uint8Array(view.buffer);
}
