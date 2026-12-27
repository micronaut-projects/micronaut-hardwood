package io.micronaut.hardwood.graal;

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.CompressionCodec;
import dev.hardwood.reader.FilterPredicate;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.row.PqFile;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.RowWriteResult;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetReadOptions;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.hardwood.serde.ParquetWriteOptions;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs in the JVM with {@code test} and in a native image with {@code nativeTest}.
 */
@MicronautTest(startApplication = false)
class NativeRoundTripTest {

    private static final UUID ORDER_1_REF = UUID.fromString("7f1c2b1e-0d55-4f0e-8a53-0a0f4a8f4b11");
    private static final UUID ORDER_2_REF = UUID.fromString("0c2b9d5e-55a1-4d5e-9b0a-2f5a3b9d7c22");

    private static final List<Order> ORDERS = List.of(
        new Order(1, ORDER_1_REF, Order.Status.PAID, new BigDecimal("12.50"), BigInteger.valueOf(3),
            Duration.ofSeconds(45), LocalDate.of(2026, 1, 5), LocalTime.of(10, 15, 30),
            LocalDateTime.of(2026, 1, 7, 9, 0), Instant.parse("2026-01-05T10:15:30Z"),
            OffsetDateTime.of(2026, 1, 5, 10, 15, 30, 0, ZoneOffset.UTC), true,
            new Order.Address("Main Street", "London"),
            List.of(new Order.Line("tea", 2), new Order.Line("milk", 1)),
            Map.of("tea", 10, "milk", 0), Map.of(1, "rush"),
            List.of(0.5f, -1f, 2f), Optional.of("SAVE10"), OptionalInt.of(2), 4.5,
            1.5f, Map.of("channel", "web", "steps", List.of(1, 2)), new Order.Address("High Street", null),
            JsonNode.createObjectNode(Map.of("total", JsonNode.createNumberNode(new BigDecimal("12.50")))),
            PqFile.external("s3://receipts/1.pdf")),
        new Order(2, ORDER_2_REF, Order.Status.OPEN, new BigDecimal("0.00"), BigInteger.ZERO,
            Duration.ZERO, LocalDate.EPOCH, LocalTime.MIDNIGHT,
            LocalDateTime.of(1970, 1, 1, 0, 0), Instant.EPOCH,
            OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC), false,
            null, List.of(), Map.of(), Map.of(),
            List.of(0f, 0f, 0f), Optional.empty(), OptionalInt.empty(), null,
            0, Map.of(), new Order.Address("High Street", "Leeds"), JsonNode.nullNode(), null));

    @Inject
    ParquetMapper parquet;

    @Inject
    ParquetSchemaDefinition<Order> schema;

    @Test
    void theGeneratedSchemaIsInjected() {
        assertEquals(Argument.of(Order.class), schema.type());
        assertSame(OrderParquetSchema.SCHEMA, schema.schema());
    }

    @ParameterizedTest
    @EnumSource(value = CompressionCodec.class, names = {"UNCOMPRESSED", "GZIP", "ZSTD", "SNAPPY", "LZ4_RAW", "BROTLI"})
    void recordsAreReadAsTheyWereWrittenWithCodec(CompressionCodec codec, @TempDir Path directory) throws IOException {
        Path path = write(directory, codec);

        try (ParquetRecordReader<Order> reader = parquet.reader(path, Order.class)) {
            assertEquals(ORDERS, reader.stream().toList());
        }
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path))) {
            assertEquals(codec, reader.getFileMetaData().rowGroups().getFirst().columns().getFirst().metaData().codec());
        }
    }

    @Test
    void aFewColumnsAreReadAndFiltered(@TempDir Path directory) throws IOException {
        Path path = write(directory, CompressionCodec.ZSTD);

        try (ParquetRecordReader<OrderSummary> reader = parquet.reader(path, OrderSummary.class)) {
            assertEquals(List.of(new OrderSummary(1, new BigDecimal("12.50")), new OrderSummary(2, new BigDecimal("0.00"))), reader.stream().toList());
        }

        ParquetReadOptions filter = ParquetReadOptions.builder()
            .filter(FilterPredicate.eq("reference", ORDER_2_REF))
            .build();
        try (ParquetRecordReader<OrderSummary> reader = parquet.reader(path, OrderSummary.class, filter)) {
            assertEquals(List.of(new OrderSummary(2, new BigDecimal("0.00"))), reader.stream().toList());
        }
    }

    @Test
    void tryWriteAbortAndUntypedReadsWork(@TempDir Path directory) throws IOException {
        Path aborted = directory.resolve("aborted.parquet");
        try (ParquetRecordWriter<Order> writer = parquet.writer(aborted, Order.class)) {
            writer.write(ORDERS.getFirst());
            writer.abort();
        }
        assertFalse(Files.exists(aborted));

        Path path = directory.resolve("try.parquet");
        Order invalid = new Order(3, null, Order.Status.OPEN, new BigDecimal("1.00"), BigInteger.ONE,
            Duration.ZERO, LocalDate.EPOCH, LocalTime.MIDNIGHT,
            LocalDateTime.of(1970, 1, 1, 0, 0), Instant.EPOCH,
            OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC), false,
            null, List.of(), Map.of(), Map.of(),
            List.of(0f, 0f, 0f), Optional.empty(), OptionalInt.empty(), null,
            0, Map.of(), new Order.Address("High Street", "Leeds"), JsonNode.nullNode(), null);
        try (ParquetRecordWriter<Order> writer = parquet.writer(path, Order.class)) {
            assertInstanceOf(RowWriteResult.Staged.class, writer.tryWrite(ORDERS.getFirst()));
            assertInstanceOf(RowWriteResult.Rejected.class, writer.tryWrite(invalid));
        }

        try (ParquetRecordReader<JsonNode> reader = parquet.reader(path, JsonNode.class)) {
            List<JsonNode> nodes = reader.stream().toList();
            assertEquals(1, nodes.size());
            assertEquals(1L, nodes.getFirst().get("id").getLongValue());
        }
        try (ParquetRecordReader<Map<String, Object>> reader = parquet.reader(path, Argument.mapOf(String.class, Object.class))) {
            List<Map<String, Object>> rows = reader.stream().toList();
            assertEquals(1, rows.size());
            assertEquals(1L, rows.getFirst().get("id"));
        }
    }

    @Test
    void runtimeSerializersWorkInNativeImage(@TempDir Path directory) throws IOException {
        try (ApplicationContext runtime = ApplicationContext.run(Map.of(
            "micronaut.serde.serialization.disable-generated-serializer", true,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ParquetMapper mapper = runtime.getBean(ParquetMapper.class);
            Path path = directory.resolve("runtime.parquet");
            try (ParquetRecordWriter<Order> writer = mapper.writer(path, Order.class)) {
                writer.writeAll(ORDERS);
            }
            try (ParquetRecordReader<Order> reader = mapper.reader(path, Order.class)) {
                assertEquals(ORDERS, reader.stream().toList());
            }
            assertTrue(Files.exists(path));
        }
    }

    @Test
    void theMapperWorksWithoutAnApplicationContext(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("standalone.parquet");
        try (ParquetMapper.CloseableParquetMapper mapper = ParquetMapper.create(Map.of("micronaut.hardwood.threads", 1));
             ParquetRecordWriter<Order> writer = mapper.writer(path, Order.class)) {
            writer.writeAll(ORDERS);
        }
        try (ParquetRecordReader<Order> reader = ParquetMapper.getDefault().reader(path, Order.class)) {
            assertEquals(ORDERS, reader.stream().toList());
        }
    }

    private Path write(Path directory, CompressionCodec codec) throws IOException {
        Path path = directory.resolve("orders-" + codec.name().toLowerCase() + ".parquet");
        ParquetWriteOptions options = ParquetWriteOptions.builder()
            .writerConfig(builder -> builder.compression(Compression.of(codec)))
            .build();
        try (ParquetRecordWriter<Order> writer = parquet.writer(OutputFile.of(path), Order.class, options)) {
            writer.writeAll(ORDERS);
        }
        return path;
    }
}
