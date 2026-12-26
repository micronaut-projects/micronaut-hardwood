/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.hardwood.serde;

import dev.hardwood.InputFile;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exchanges files with an implementation of Parquet other than Hardwood.
 */
class DuckDbTest {

    @Test
    void duckDbReadsAFile(@TempDir Path directory) throws IOException, SQLException {
        Path path = directory.resolve("orders.parquet");
        List<Order> orders = List.of(
            new Order(1, State.OPEN, new BigDecimal("12.34"), LocalDate.of(2024, 2, 29), LocalTime.of(1, 2, 3), LocalDateTime.of(2024, 1, 2, 3, 4, 5),
                Instant.parse("2024-01-02T03:04:05.123456Z"), new UUID(1, 2), new Customer("Ada", null), List.of("a", "b"),
                Map.of("x", List.of(1, 2)), new byte[] {1, 2}, new float[] {1, 2, 3}),
            new Order(2, State.CLOSED, BigDecimal.ONE, LocalDate.EPOCH, LocalTime.MIN, LocalDateTime.of(1969, 1, 1, 0, 0),
                Instant.EPOCH, new UUID(3, 4), null, List.of(), Map.of(), new byte[0], new float[] {4, 5, 6})
        );
        try (ApplicationContext context = ApplicationContext.run();
             FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            file.write(ParquetFixture.encode(context, Order.class, orders));
        }

        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
             PreparedStatement statement = connection.prepareStatement("""
                 SELECT id, state::VARCHAR, total, day::VARCHAR, "at"::VARCHAR, "local"::VARCHAR, epoch_us(created), ref::VARCHAR,
                        customer.name, customer.vip, len(tags), tags[2], attributes['x'][2], hex(data), vector[3]
                 FROM read_parquet(?) ORDER BY id""")) {
            statement.setString(1, path.toString());
            ResultSet rows = statement.executeQuery();
            assertTrue(rows.next());
            assertEquals("1|OPEN|12.34|2024-02-29|01:02:03|2024-01-02 03:04:05|1704164645123456|00000000-0000-0001-0000-000000000002|Ada|null|2|b|2|0102|3.0", row(rows));
            assertTrue(rows.next());
            assertEquals("2|CLOSED|1.00|1970-01-01|00:00:00|1969-01-01 00:00:00|0|00000000-0000-0003-0000-000000000004|null|null|0|null|null||6.0", row(rows));
            assertFalse(rows.next());
        }
    }

    @Test
    void readsAFileOfDuckDb(@TempDir Path directory) throws IOException, SQLException {
        Path path = directory.resolve("duckdb.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:"); Statement statement = connection.createStatement()) {
            statement.execute("""
                COPY (
                    SELECT i AS id, (i %% 100)::TINYINT AS small, 'n' || i AS name, 'OPEN'::ENUM ('OPEN', 'CLOSED') AS state, (i / 4)::DECIMAL(12, 2) AS total,
                           DATE '2024-02-29' AS day, TIME '01:02:03' AS "time", TIMESTAMP '2024-01-02 03:04:05' AS "local",
                           TIMESTAMPTZ '2024-01-02 03:04:05.123456+00' AS created, '00000000-0000-0001-0000-000000000002'::UUID AS ref,
                           CASE WHEN i %% 2 = 0 THEN {'name': 'Ada', 'vip': NULL::BOOLEAN, 'unused': 1} END AS customer,
                           ['a', 'b'] AS tags, MAP {'x': [1, 2]} AS attributes, 'ab'::BLOB AS data, 'unused' AS unused
                    FROM range(3000) t(i)
                ) TO '%s' (FORMAT parquet, COMPRESSION gzip, ROW_GROUP_SIZE 1000)""".formatted(path.toString().replace("'", "''")));
        }
        List<Foreign> records;
        try (ApplicationContext context = ApplicationContext.run()) {
            records = ParquetFixture.decode(context, Argument.of(Foreign.class), InputFile.of(path));
        }

        assertEquals(3000, records.size());
        for (int i = 0; i < records.size(); i++) {
            Foreign actual = records.get(i);
            assertEquals(new Foreign(i, i % 100, "n" + i, State.OPEN, BigDecimal.valueOf(i * 25L, 2), LocalDate.of(2024, 2, 29), LocalTime.of(1, 2, 3),
                LocalDateTime.of(2024, 1, 2, 3, 4, 5), Instant.parse("2024-01-02T03:04:05.123456Z"), new UUID(1, 2),
                i % 2 == 0 ? new Customer("Ada", null) : null, List.of("a", "b"), Map.of("x", List.of(1, 2)), actual.data()), actual);
            assertArrayEquals(new byte[] {'a', 'b'}, actual.data());
        }
    }

    private static String row(ResultSet rows) throws SQLException {
        StringBuilder row = new StringBuilder();
        for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) {
            row.append(i == 1 ? "" : "|").append(rows.getObject(i));
        }
        return row.toString();
    }

    enum State {
        OPEN, CLOSED
    }

    @Serdeable
    record Foreign(long id, int small, String name, State state, BigDecimal total, LocalDate day, LocalTime time, LocalDateTime local, Instant created,
                   UUID ref, @Nullable Customer customer, List<String> tags, Map<String, List<Integer>> attributes, byte[] data) {
    }

    @Serdeable
    record Customer(String name, @Nullable Boolean vip) {
    }

    @Serdeable
    @ParquetSchema
    record Order(long id, State state, @ParquetField(precision = 10, scale = 2) BigDecimal total, LocalDate day, LocalTime at, LocalDateTime local,
                 Instant created, UUID ref, @Nullable Customer customer, List<String> tags, Map<String, List<Integer>> attributes, byte[] data,
                 @ParquetField(dimensions = 3) float[] vector) {
    }
}
