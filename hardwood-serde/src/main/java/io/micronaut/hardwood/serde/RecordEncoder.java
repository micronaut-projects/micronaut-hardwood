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

import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.RowWriteResult;
import dev.hardwood.writer.RowWriter;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.SerdeConfiguration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Writes records of one type to the rows of one file. It is not thread safe.
 *
 * @param <T> The type of the records
 */
@Internal
final class RecordEncoder<T> {

    private final Argument<T> type;
    private final ParquetSerdeRegistry registry;
    private final @Nullable Class<?> view;
    private Serializer.EncoderContext context;
    private final Serializer<? super T> serializer;
    private final ParquetEncoder encoder;
    private final Consumer<StructBuilder> filler = this::fill;
    private @Nullable T next;

    /**
     * @param registry The serializers
     * @param schema   The schema of the file
     * @param type     The type of the records
     * @throws IOException if the type cannot be serialized
     */
    RecordEncoder(ParquetSerdeRegistry registry, FileSchema schema, Argument<T> type) throws IOException {
        this(registry, schema, type, null);
    }

    /**
     * @param registry The serializers
     * @param schema   The schema of the file
     * @param type     The type of the records
     * @param view     The optional serialization view
     * @throws IOException if the type cannot be serialized
     */
    RecordEncoder(ParquetSerdeRegistry registry, FileSchema schema, Argument<T> type, @Nullable Class<?> view) throws IOException {
        this.type = type;
        this.registry = registry;
        this.view = view;
        this.context = registry.newEncoderContext(view);
        int maxDepth = context.getSerdeConfiguration()
            .map(SerdeConfiguration::getMaximumNestingDepth)
            .orElse(ColumnNode.DEFAULT_MAX_DEPTH);
        this.encoder = new ParquetEncoder(schema, registry.documents(), maxDepth);
        this.serializer = context.findSerializer(type).createSpecific(context, type);
        this.context.close();
    }

    /**
     * Write a record. Any exception fails the file, see {@link RowWriter#writeRow(Consumer)}.
     *
     * @param rows     The rows of the file
     * @param instance The record
     * @throws IOException if the record cannot be written
     */
    void write(RowWriter rows, T instance) throws IOException {
        next = instance;
        try {
            rows.writeRow(filler);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            next = null;
        }
    }

    /**
     * Write a record unless a column cannot hold one of its values, see {@link RowWriter#tryWriteRow(Consumer)}.
     *
     * @param rows     The rows of the file
     * @param instance The record
     * @return Whether the record is written
     * @throws IOException if the record cannot be written for another reason, which fails the file
     */
    RowWriteResult tryWrite(RowWriter rows, T instance) throws IOException {
        next = instance;
        try {
            return rows.tryWriteRow(filler);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            next = null;
        }
    }

    private void fill(StructBuilder row) {
        encoder.startRecord(row);
        try {
            serializer.serialize(encoder, context, type, Objects.requireNonNull(next));
            // Every record is a document of its own, so clear document-scoped identifier state for reuse
            context.close();
        } catch (IOException | RuntimeException e) {
            context = registry.newEncoderContext(view);
            RuntimeException rejection = encoder.rejection();
            if (rejection != null) {
                throw rejection;
            }
            if (e instanceof IOException io) {
                throw new UncheckedIOException(io);
            }
            throw (RuntimeException) e;
        }
    }
}
