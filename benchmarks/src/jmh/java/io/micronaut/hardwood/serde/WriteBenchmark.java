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

import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.RowWriter;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;

/**
 * Compares the encoder with rows that are written by hand. Results are the time per record, including the
 * encoding of its share of the file.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(3)
public class WriteBenchmark {

    static final int RECORDS = 100_000;

    /**
     * How records are written: by hand, or by the encoder with a generated or a runtime serializer.
     */
    @Param({"byHand", "generated", "runtime"})
    private String writer;

    private List<Flat> flat;
    private List<Nested> nested;
    private ApplicationContext context;
    private ParquetSerdeRegistry registry;

    @Setup
    public void setUp() {
        flat = flatRecords();
        nested = nestedRecords();
        context = ApplicationContext.run(Map.of("micronaut.serde.serialization.disable-generated-serializer", writer.equals("runtime")));
        registry = registry(context);
    }

    static List<Flat> flatRecords() {
        return IntStream.range(0, RECORDS)
            .mapToObj(i -> new Flat(i, "name" + i % 1000, i % 90, i * 0.5, LocalDate.EPOCH.plusDays(i % 10_000), Instant.ofEpochSecond(i), i % 3 == 0 ? null : "note"))
            .toList();
    }

    static List<Nested> nestedRecords() {
        return IntStream.range(0, RECORDS)
            .mapToObj(i -> new Nested(i, new Address("city" + i % 100, i % 2 == 0 ? null : "10115"), List.of("a" + i % 10, "b"),
                List.of(new Address("Rome", null), new Address("Oslo", "0150")), Map.of("x", i, "y", 2)))
            .toList();
    }

    static ParquetSerdeRegistry registry(ApplicationContext context) {
        return new ParquetSerdeRegistry(context, context.getBean(SerdeIntrospections.class), context.getBean(ConversionService.class),
            context.getBean(SerdeConfiguration.class), context.getBean(SerializationConfiguration.class), context.getBean(DeserializationConfiguration.class));
    }

    @TearDown
    public void tearDown() {
        context.close();
    }

    @Benchmark
    @OperationsPerInvocation(RECORDS)
    public Object flat() throws IOException {
        return write(Flat.class, WriteBenchmark$FlatParquetSchema.SCHEMA, flat, (row, value) -> {
            row.setLong("id", value.id())
                .setString("name", value.name())
                .setInt("age", value.age())
                .setDouble("score", value.score())
                .setDate("day", value.day())
                .setTimestamp("created", value.created());
            if (value.note() != null) {
                row.setString("note", value.note());
            }
        });
    }

    @Benchmark
    @OperationsPerInvocation(RECORDS)
    public Object nested() throws IOException {
        return write(Nested.class, WriteBenchmark$NestedParquetSchema.SCHEMA, nested, (row, value) -> row
            .setLong("id", value.id())
            .setStruct("address", address -> fill(address, value.address()))
            .setList("tags", list -> value.tags().forEach(list::addString))
            .setList("previous", list -> value.previous().forEach(previous -> list.addStruct(address -> fill(address, previous))))
            .setMap("scores", map -> value.scores().forEach((key, score) -> map.addStringKey(key).setIntValue(score))));
    }

    private static void fill(StructBuilder row, Address address) {
        row.setString("city", address.city());
        if (address.zip() != null) {
            row.setString("zip", address.zip());
        }
    }

    private <T> Object write(Class<T> type, FileSchema schema, List<T> records, BiConsumer<StructBuilder, T> filler) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter fileWriter = ParquetFileWriter.create(file, schema)) {
            RowWriter rows = fileWriter.rowWriter();
            if (writer.equals("byHand")) {
                for (T instance : records) {
                    rows.writeRow(row -> filler.accept(row, instance));
                }
            } else {
                try (RecordEncoder<T> encoder = new RecordEncoder<>(registry, schema, Argument.of(type))) {
                    for (T instance : records) {
                        encoder.write(rows, instance);
                    }
                }
            }
        }
        return file.buffer();
    }

    @Serdeable
    @ParquetSchema
    record Flat(long id, String name, int age, double score, LocalDate day, Instant created, @Nullable String note) {
    }

    @Serdeable
    @ParquetSchema
    record Nested(long id, Address address, List<String> tags, List<Address> previous, Map<String, Integer> scores) {
    }

    @Serdeable
    record Address(String city, @Nullable String zip) {
    }
}
