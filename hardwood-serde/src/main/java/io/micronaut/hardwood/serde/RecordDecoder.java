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
import io.micronaut.serde.config.SerdeConfiguration;
import org.jspecify.annotations.Nullable;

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
    private final @Nullable Class<?> view;
    private final Deserializer<? extends T> deserializer;
    private final RequiredColumns required;
    private final ColumnNode.Struct columns;
    private final ColumnProjection projection;
    private final ParquetDecoder.RootDecoder rootDecoder;
    private Deserializer.DecoderContext decoderContext;

    /**
     * @param registry The deserializers
     * @param schema   The schema of the file
     * @param type     The type of the records
     * @throws IOException if the type cannot be deserialized or the file has not got a column it requires
     */
    RecordDecoder(ParquetSerdeRegistry registry, FileSchema schema, Argument<T> type) throws IOException {
        this(registry, schema, type, null);
    }

    /**
     * @param registry The deserializers
     * @param schema   The schema of the file
     * @param type     The type of the records
     * @param view     The optional deserialization view
     * @throws IOException if the type cannot be deserialized or the file has not got a column it requires
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    RecordDecoder(ParquetSerdeRegistry registry, FileSchema schema, Argument<T> type, @Nullable Class<?> view) throws IOException {
        this.type = type;
        this.registry = registry;
        this.view = view;
        this.decoderContext = registry.newDecoderContext(view);
        this.deserializer = decoderContext.findDeserializer(type).createSpecific(decoderContext, (Argument) type);
        int maxDepth = decoderContext.getSerdeConfiguration()
            .map(SerdeConfiguration::getMaximumNestingDepth)
            .orElse(ColumnNode.DEFAULT_MAX_DEPTH);
        decoderContext.close();
        this.required = new RequiredColumns(registry.introspections());
        SchemaNode.GroupNode file = schema.getRootNode();
        Set<String> names = PropertyNames.of(registry.introspections(), type, deserializer);
        if (names == null || file.children().isEmpty()) {
            columns = new ColumnNode.Struct(file, column -> true, 0, maxDepth);
            if (names != null) {
                required.check(type, names, columns);
            }
            projection = ColumnProjection.all();
        } else {
            ColumnNode.Struct selected = new ColumnNode.Struct(file, names::contains, 0, maxDepth);
            required.check(type, names, selected);
            if (selected.unread.isEmpty()) {
                columns = selected;
                projection = ColumnProjection.all();
            } else if (hasDottedColumn(selected)) {
                // Hardwood treats dots in ColumnProjection.columns as nested path separators
                columns = new ColumnNode.Struct(file, column -> true, 0, maxDepth);
                projection = ColumnProjection.all();
            } else if (selected.columns.length == 0) {
                String countColumn = columnToCount(file);
                if (countColumn.indexOf('.') >= 0) {
                    columns = new ColumnNode.Struct(file, column -> true, 0, maxDepth);
                    projection = ColumnProjection.all();
                } else {
                    columns = selected;
                    projection = ColumnProjection.columns(countColumn);
                }
            } else {
                columns = selected;
                projection = ColumnProjection.columns(Arrays.stream(selected.columns).map(ColumnNode::name).distinct().toArray(String[]::new));
            }
        }
        this.rootDecoder = ParquetDecoder.root(columns, required, registry.documents(), maxDepth);
    }

    private static boolean hasDottedColumn(ColumnNode.Struct struct) {
        for (ColumnNode column : struct.columns) {
            if (column.name().indexOf('.') >= 0) {
                return true;
            }
        }
        return false;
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
        try {
            T record = deserializer.deserialize(rootDecoder.reset(rows), decoderContext, type);
            decoderContext.close();
            return record;
        } catch (IOException | RuntimeException e) {
            decoderContext = registry.newDecoderContext(view);
            throw e;
        }
    }
}
