package io.micronaut.hardwood.graal;

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.CompressionCodec;
import dev.hardwood.reader.ParquetFileReader;
import io.micronaut.context.annotation.Property;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Runs in the JVM with {@code test} and in a native image with {@code nativeTest}.
 */
@MicronautTest(startApplication = false)
@Property(name = "micronaut.hardwood.writer.compression", value = "gzip")
class NativeRoundTripTest {

    private static final List<Order> ORDERS = List.of(
        new Order(1, UUID.fromString("7f1c2b1e-0d55-4f0e-8a53-0a0f4a8f4b11"), Order.Status.PAID, new BigDecimal("12.50"),
            LocalDate.of(2026, 1, 5), LocalTime.of(10, 15, 30), LocalDateTime.of(2026, 1, 7, 9, 0), Instant.parse("2026-01-05T10:15:30Z"), true, new Order.Address("Main Street", "London"),
            List.of(new Order.Line("tea", 2), new Order.Line("milk", 1)), Map.of("tea", 10, "milk", 0), List.of(0.5f, -1f, 2f), 4.5),
        new Order(2, UUID.fromString("0c2b9d5e-55a1-4d5e-9b0a-2f5a3b9d7c22"), Order.Status.OPEN, new BigDecimal("0.00"),
            LocalDate.EPOCH, LocalTime.MIDNIGHT, LocalDateTime.of(1970, 1, 1, 0, 0), Instant.EPOCH, false, null, List.of(), Map.of(), List.of(0f, 0f, 0f), null));

    @Inject
    ParquetMapper parquet;

    @Inject
    ParquetSchemaDefinition<Order> schema;

    @Test
    void theGeneratedSchemaIsInjected() {
        assertSame(OrderParquetSchema.SCHEMA, schema.schema());
    }

    @Test
    void recordsAreReadAsTheyWereWritten(@TempDir Path directory) throws IOException {
        Path path = write(directory);

        try (ParquetRecordReader<Order> reader = parquet.reader(InputFile.of(path), Order.class)) {
            assertEquals(ORDERS, reader.stream().toList());
        }
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path))) {
            assertEquals(CompressionCodec.GZIP, reader.getFileMetaData().rowGroups().getFirst().columns().getFirst().metaData().codec());
        }
    }

    @Test
    void aFewColumnsAreRead(@TempDir Path directory) throws IOException {
        try (ParquetRecordReader<OrderSummary> reader = parquet.reader(InputFile.of(write(directory)), OrderSummary.class)) {
            assertEquals(List.of(new OrderSummary(1, new BigDecimal("12.50")), new OrderSummary(2, new BigDecimal("0.00"))), reader.stream().toList());
        }
    }

    private Path write(Path directory) throws IOException {
        Path path = directory.resolve("orders.parquet");
        try (ParquetRecordWriter<Order> writer = parquet.writer(OutputFile.of(path), Order.class)) {
            writer.writeAll(ORDERS);
        }
        return path;
    }
}
