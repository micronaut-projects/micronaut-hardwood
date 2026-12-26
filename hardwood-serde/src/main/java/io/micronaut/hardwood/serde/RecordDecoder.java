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

import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.ColumnProjection;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.schema.SchemaNode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Keys;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;

/**
 * Reads records of one type from the rows of files with one schema. It is not thread safe.
 *
 * @param <T> The type of the records
 */
@Internal
final class RecordDecoder<T> implements AutoCloseable {

    private final Argument<T> type;
    private final Deserializer.DecoderContext context;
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
        this.context = registry.newDecoderContext(null);
        this.deserializer = context.findDeserializer(type).createSpecific(context, (Argument) type);
        this.required = new RequiredColumns(registry.introspections());
        SchemaNode.GroupNode file = schema.getRootNode();
        Keys keys = ColumnProbe.probe(file, (Deserializer) deserializer, context, type);
        ColumnNode.Struct selected = null;
        if (keys != null) {
            Set<String> names = Set.copyOf(Arrays.asList(ColumnNode.Struct.names(keys)));
            selected = new ColumnNode.Struct(file, names::contains);
            required.check(type, keys, selected, "");
        }
        // A file has to be read by at least one of its columns for the number of its records
        if (selected == null || selected.columns.length == 0 || selected.columns.length == file.children().size()) {
            columns = new ColumnNode.Struct(file, column -> true);
            projection = ColumnProjection.all();
        } else {
            columns = selected;
            projection = ColumnProjection.columns(Arrays.stream(selected.columns).map(ColumnNode::name).distinct().toArray(String[]::new));
        }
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
     * Read the record of the current row.
     *
     * @param rows The rows of the file
     * @return The record
     * @throws IOException if the record cannot be read
     */
    T read(RowReader rows) throws IOException {
        return deserializer.deserialize(ParquetDecoder.of(rows, columns, required), context, type);
    }

    @Override
    public void close() throws IOException {
        context.close();
    }
}
