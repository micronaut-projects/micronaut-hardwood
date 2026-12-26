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

import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.ColumnProjection;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.schema.SchemaNode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Deserializer;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;

/**
 * Reads records of one type from the rows of files with one schema. It is not thread safe.
 *
 * @param <T> The type of the records
 */
@Internal
final class RecordDecoder<T> {

    private final Argument<T> type;
    private final ParquetSerdeRegistry registry;
    private final Deserializer<? extends T> deserializer;
    private final RequiredColumns required;
    private final ColumnNode.Struct columns;
    private final ColumnProjection projection;

    /**
     * @param registry The deserializers
     * @param schema   The schema of the file
     * @param type     The type of the records
     * @throws IOException if the type cannot be deserialized or the file has not got a column it requires
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    RecordDecoder(ParquetSerdeRegistry registry, FileSchema schema, Argument<T> type) throws IOException {
        this.type = type;
        this.registry = registry;
        try (Deserializer.DecoderContext context = registry.newDecoderContext(null)) {
            this.deserializer = context.findDeserializer(type).createSpecific(context, (Argument) type);
        }
        this.required = new RequiredColumns(registry.introspections());
        SchemaNode.GroupNode file = schema.getRootNode();
        Set<String> names = PropertyNames.of(registry.introspections(), type, deserializer);
        columns = new ColumnNode.Struct(file, names == null ? column -> true : names::contains);
        if (names != null) {
            required.check(type, names, false, columns, "");
        }
        if (columns.unread.isEmpty()) {
            projection = ColumnProjection.all();
        } else if (columns.columns.length == 0) {
            projection = ColumnProjection.columns(columnToCount(file));
        } else {
            projection = ColumnProjection.columns(Arrays.stream(columns.columns).map(ColumnNode::name).distinct().toArray(String[]::new));
        }
    }

    /**
     * The number of records is only known by reading a column.
     */
    private static String columnToCount(SchemaNode.GroupNode file) {
        return file.children().stream()
            .filter(column -> column instanceof SchemaNode.PrimitiveNode primitive && primitive.type() != PhysicalType.BYTE_ARRAY
                && primitive.repetitionType() != RepetitionType.REPEATED)
            .findFirst()
            .orElseGet(() -> file.children().getFirst())
            .name();
    }

    /**
     * The columns to read. The rows have to be read with exactly these.
     *
     * @return The projection
     */
    ColumnProjection projection() {
        return projection;
    }

    /**
     * Read the record of the current row. Every record is a document of its own, so it cannot refer to an
     * object in another one.
     *
     * @param rows The rows of the file
     * @return The record
     * @throws IOException if the record cannot be read
     */
    T read(RowReader rows) throws IOException {
        try (Deserializer.DecoderContext context = registry.newDecoderContext(null)) {
            return deserializer.deserialize(ParquetDecoder.of(rows, columns, required), context, type);
        }
    }
}
