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
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Writes records to memory, with the encoder and by hand, and reads them.
 */
final class ParquetFixture {

    private ParquetFixture() {
    }

    static ParquetSerdeRegistry registry(ApplicationContext context) {
        return new ParquetSerdeRegistry(
            context,
            context.getBean(SerdeIntrospections.class),
            context.getBean(ConversionService.class),
            context.getBean(SerdeConfiguration.class),
            context.getBean(SerializationConfiguration.class),
            context.getBean(DeserializationConfiguration.class)
        );
    }

    @SuppressWarnings("unchecked")
    static <T> FileSchema schema(ApplicationContext context, Class<T> type) {
        return context.getBeansOfType(ParquetSchemaDefinition.class).stream()
            .filter(definition -> definition.type().getType().equals(type))
            .map(definition -> ((ParquetSchemaDefinition<T>) definition).schema())
            .findFirst()
            .orElseThrow();
    }

    static <T> ByteBuffer encode(ApplicationContext context, Class<T> type, List<T> records) throws IOException {
        return encode(context, type, schema(context, type), records);
    }

    static <T> ByteBuffer encode(ApplicationContext context, Class<T> type, FileSchema schema, List<T> records) throws IOException {
        return encode(context, type, schema, null, records);
    }

    static <T> ByteBuffer encode(ApplicationContext context, Class<T> type, FileSchema schema, @Nullable Class<?> view, List<T> records) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        RecordEncoder<T> encoder = new RecordEncoder<>(registry(context), schema, Argument.of(type), view);
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema)) {
            for (T instance : records) {
                encoder.write(writer.rowWriter(), instance);
            }
        }
        return file.buffer();
    }

    static <T> List<T> decode(ApplicationContext context, Class<T> type, ByteBuffer file) throws IOException {
        return decode(context, Argument.of(type), InputFile.of(file));
    }

    static <T> List<T> decode(ApplicationContext context, Argument<T> type, InputFile file) throws IOException {
        return decode(context, type, null, file);
    }

    static <T> List<T> decode(ApplicationContext context, Argument<T> type, @Nullable Class<?> view, InputFile file) throws IOException {
        List<T> records = new ArrayList<>();
        try (ParquetFileReader reader = ParquetFileReader.open(file)) {
            RecordDecoder<T> decoder = new RecordDecoder<>(registry(context), reader.getFileSchema(), type, view);
            try (RowReader rows = reader.buildRowReader().projection(decoder.projection()).build()) {
                while (rows.hasNext()) {
                    rows.next();
                    records.add(decoder.read(rows));
                }
            }
        }
        return records;
    }

    static <T> ByteBuffer byHand(FileSchema schema, List<T> records, BiConsumer<StructBuilder, T> filler) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema)) {
            for (T instance : records) {
                writer.rowWriter().writeRow(row -> filler.accept(row, instance));
            }
        }
        return file.buffer();
    }
}
