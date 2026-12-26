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
import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.PqStruct;
import dev.hardwood.row.StructAccessor;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.serde.WriteBenchmark.Address;
import io.micronaut.hardwood.serde.WriteBenchmark.Flat;
import io.micronaut.hardwood.serde.WriteBenchmark.Nested;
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
import org.openjdk.jmh.infra.Blackhole;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Compares the decoder with records that are created by hand. Results are the time per record, including
 * the decoding of its share of the file.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(3)
public class ReadBenchmark {

    /**
     * How records are read: by hand, or by the decoder with a generated or a runtime deserializer.
     */
    @Param({"byHand", "generated", "runtime"})
    private String reader;

    private ByteBuffer flat;
    private ByteBuffer nested;
    private ApplicationContext context;
    private ParquetSerdeRegistry registry;

    @Setup
    public void setUp() throws IOException {
        context = ApplicationContext.run(Map.of("micronaut.serde.deserialization.disable-generated-deserializer", reader.equals("runtime")));
        registry = WriteBenchmark.registry(context);
        flat = write(Flat.class, WriteBenchmark$FlatParquetSchema.SCHEMA, WriteBenchmark.flatRecords());
        nested = write(Nested.class, WriteBenchmark$NestedParquetSchema.SCHEMA, WriteBenchmark.nestedRecords());
    }

    @TearDown
    public void tearDown() {
        context.close();
    }

    @Benchmark
    @OperationsPerInvocation(WriteBenchmark.RECORDS)
    public void flat(Blackhole blackhole) throws IOException {
        read(Flat.class, flat, blackhole, row -> new Flat(row.getLong(0), row.getString(1), row.getInt(2), row.getDouble(3), row.getDate(4),
            row.getTimestamp(5), row.getString(6)));
    }

    @Benchmark
    @OperationsPerInvocation(WriteBenchmark.RECORDS)
    public void nested(Blackhole blackhole) throws IOException {
        read(Nested.class, nested, blackhole, row -> {
            List<Address> previous = new ArrayList<>();
            for (PqStruct address : row.getList(3).structs()) {
                previous.add(address(address));
            }
            Map<String, Integer> scores = new HashMap<>();
            for (PqMap.Entry entry : row.getMap(4).getEntries()) {
                scores.put(entry.getStringKey(), entry.getIntValue());
            }
            return new Nested(row.getLong(0), address(row.getStruct(1)), new ArrayList<>(row.getList(2).strings()), previous, scores);
        });
    }

    private static Address address(StructAccessor row) {
        return new Address(row.getString(0), row.getString(1));
    }

    private <T> void read(Class<T> type, ByteBuffer file, Blackhole blackhole, Function<StructAccessor, T> byHand) throws IOException {
        try (ParquetFileReader fileReader = ParquetFileReader.open(InputFile.of(file))) {
            if (reader.equals("byHand")) {
                try (RowReader rows = fileReader.rowReader()) {
                    while (rows.hasNext()) {
                        rows.next();
                        blackhole.consume(byHand.apply(rows));
                    }
                }
                return;
            }
            try (RecordDecoder<T> decoder = new RecordDecoder<>(registry, fileReader.getFileSchema(), Argument.of(type));
                 RowReader rows = fileReader.buildRowReader().projection(decoder.projection()).build()) {
                while (rows.hasNext()) {
                    rows.next();
                    blackhole.consume(decoder.read(rows));
                }
            }
        }
    }

    private <T> ByteBuffer write(Class<T> type, FileSchema schema, List<T> records) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema);
             RecordEncoder<T> encoder = new RecordEncoder<>(registry, schema, Argument.of(type))) {
            for (T instance : records) {
                encoder.write(writer.rowWriter(), instance);
            }
        }
        return file.buffer();
    }
}
