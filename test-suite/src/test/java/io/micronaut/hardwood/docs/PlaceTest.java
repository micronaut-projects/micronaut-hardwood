package io.micronaut.hardwood.docs;

import dev.hardwood.row.PqFile;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest(startApplication = false)
class PlaceTest {

    @Inject
    ParquetMapper parquet;

    @Test
    void logicalTypesAreInTheSchema() {
        assertEquals("""
            message place {
              required byte_array name (STRING);
              required byte_array location (GEOMETRY(OGC:CRS84));
              required byte_array details (JSON);
              required group embedding (FINITE_VECTOR(3)) {
                repeated group list {
                  required fixed_len_byte_array element (FLOAT16);
                }
              }
              required group photo (FILE) {
                optional byte_array uri (STRING);
                optional int64 offset;
                optional int64 size;
                optional byte_array content_type (STRING);
                optional byte_array checksum (STRING);
                optional byte_array inline;
              }
            }
            """.strip(), PlaceParquetSchema.SCHEMA.toString().strip());
    }

    @Test
    void writesAndReadsThem(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("places.parquet");
        Place place = new Place("Library", point(4.9, 52.4), Map.of("floors", 3, "tags", List.of("books", "quiet")),
            new float[] {0.5f, -1, 2}, PqFile.external("s3://photos/library.png"));
        try (ParquetRecordWriter<Place> places = parquet.writer(path, Place.class)) {
            places.write(place);
        }
        try (ParquetRecordReader<Place> places = parquet.reader(path, Place.class)) {
            Place read = places.stream().toList().getFirst();
            assertArrayEquals(place.location(), read.location());
            assertEquals(place.details(), read.details());
            assertArrayEquals(place.embedding(), read.embedding());
            assertEquals(place.photo(), read.photo());
        }
    }

    // A point in the binary format for shapes (WKB): the byte order, the type and the coordinates
    private static byte[] point(double longitude, double latitude) {
        return ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).putInt(1).putDouble(longitude).putDouble(latitude).array();
    }
}
