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

import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.schema.SchemaNode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Map;

/**
 * A schema node with what the encoder needs of it resolved once. It is not thread safe, because a struct
 * remembers the keys it was last written with.
 */
@Internal
sealed interface ColumnNode {

    int DEFAULT_MAX_DEPTH = 1024;

    static ColumnNode of(SchemaNode schema) throws SerdeException {
        return of(schema, DEFAULT_MAX_DEPTH);
    }

    static ColumnNode of(SchemaNode schema, int maxDepth) throws SerdeException {
        return of(schema, 0, maxDepth);
    }

    private static ColumnNode of(SchemaNode schema, int depth, int maxDepth) throws SerdeException {
        if (depth > maxDepth) {
            throw new SerdeException("The Parquet schema exceeds the maximum nesting depth of " + maxDepth);
        }
        if (schema instanceof SchemaNode.PrimitiveNode primitive) {
            return new Leaf(primitive.name(), Kind.of(primitive), unit(primitive.logicalType()), description(primitive));
        }
        SchemaNode.GroupNode group = (SchemaNode.GroupNode) schema;
        SchemaNode element = group.getListElement();
        if (element != null) {
            return new ListOf(group.name(), of(element, depth + 1, maxDepth));
        }
        SchemaNode key = group.getMapKey();
        SchemaNode value = group.getMapValue();
        if (key != null && value != null) {
            return new MapOf(group.name(), of(key, depth + 1, maxDepth), of(value, depth + 1, maxDepth));
        }
        return new Struct(group, depth, maxDepth);
    }

    private static String description(SchemaNode.PrimitiveNode node) {
        Kind kind = Kind.of(node);
        if (kind != Kind.UNSUPPORTED) {
            return kind.name();
        }
        return node.logicalType() == null ? node.type().name() : node.logicalType().toString();
    }

    private static LogicalType.@Nullable TimeUnit unit(@Nullable LogicalType type) {
        return switch (type) {
            case LogicalType.TimeType time -> time.unit();
            case LogicalType.TimestampType timestamp -> timestamp.unit();
            case null, default -> null;
        };
    }

    /**
     * @return The column name
     */
    String name();

    /**
     * @return A description of the type for error messages
     */
    String description();

    /**
     * @return The number of levels of groups below this node, including itself
     */
    int depth();

    /**
     * The values a leaf column takes.
     */
    enum Kind {
        BOOLEAN, INT, LONG, FLOAT, DOUBLE, TEXT, BINARY, DATE, TIME, INSTANT, LOCAL_DATE_TIME, DECIMAL, UUID, UNSUPPORTED;

        private static Kind of(SchemaNode.PrimitiveNode node) {
            return switch (node.logicalType()) {
                case LogicalType.StringType ignored -> TEXT;
                case LogicalType.EnumType ignored -> TEXT;
                case LogicalType.JsonType ignored -> TEXT;
                case LogicalType.DateType ignored -> DATE;
                case LogicalType.TimeType time -> time.isAdjustedToUTC() ? UNSUPPORTED : TIME;
                case LogicalType.TimestampType timestamp -> timestamp.isAdjustedToUTC() ? INSTANT : LOCAL_DATE_TIME;
                case LogicalType.DecimalType ignored -> DECIMAL;
                case LogicalType.UuidType ignored -> UUID;
                case LogicalType.Float16Type ignored -> FLOAT;
                case LogicalType.IntType ignored -> of(node.type());
                case null -> of(node.type());
                default -> UNSUPPORTED;
            };
        }

        private static Kind of(PhysicalType type) {
            return switch (type) {
                case BOOLEAN -> BOOLEAN;
                case INT32 -> INT;
                case INT64 -> LONG;
                case FLOAT -> FLOAT;
                case DOUBLE -> DOUBLE;
                case BYTE_ARRAY, FIXED_LEN_BYTE_ARRAY -> BINARY;
                default -> UNSUPPORTED;
            };
        }
    }

    /**
     * A column that holds a single value.
     *
     * @param name The name
     * @param kind The values it takes
     * @param unit The unit of a time or timestamp
     * @param description A description of the type
     */
    record Leaf(String name, Kind kind, LogicalType.@Nullable TimeUnit unit, String description) implements ColumnNode {
        @Override
        public int depth() {
            return 0;
        }
    }

    /**
     * A list or vector.
     *
     * @param name    The name
     * @param element The element
     */
    record ListOf(String name, ColumnNode element) implements ColumnNode {
        @Override
        public String description() {
            return "LIST";
        }

        @Override
        public int depth() {
            return 1 + element.depth();
        }
    }

    /**
     * A map.
     *
     * @param name  The name
     * @param key   The key
     * @param value The value
     */
    record MapOf(String name, ColumnNode key, ColumnNode value) implements ColumnNode {
        @Override
        public String description() {
            return "MAP";
        }

        @Override
        public int depth() {
            return 1 + Math.max(key.depth(), value.depth());
        }
    }

    /**
     * A group with a column per property.
     */
    final class Struct implements ColumnNode {
        private static final int UNKNOWN = -1;
        private static final int KEY_NAMES = KeysSupport.indexOf(new ParquetKeysProvider());

        final ColumnNode[] columns;
        private final String name;
        private final Map<String, Integer> indexes;
        private @Nullable Keys keys;
        private int[] keyColumns = new int[0];

        private Struct(SchemaNode.GroupNode group, int depth, int maxDepth) throws SerdeException {
            this.name = group.name();
            ColumnNode[] children = new ColumnNode[group.children().size()];
            for (int i = 0; i < children.length; i++) {
                children[i] = of(group.children().get(i), depth + 1, maxDepth);
            }
            this.columns = children;
            this.indexes = CollectionUtils.newHashMap(columns.length);
            for (int i = 0; i < columns.length; i++) {
                indexes.put(columns[i].name(), i);
            }
        }

        /**
         * The names in a set of keys.
         *
         * @param keys The keys
         * @return The name of each key
         */
        static String[] names(Keys keys) {
            return (String[]) KeysSupport.get(keys, KEY_NAMES)[0];
        }

        /**
         * The index of a column.
         *
         * @param key The column name
         * @return The index, or a negative value if there is no such column
         */
        int indexOf(String key) {
            return indexes.getOrDefault(key, UNKNOWN);
        }

        /**
         * The index of a column.
         *
         * @param keys  The keys of the type that is written
         * @param index The index of the key
         * @return The index, or a negative value if there is no such column
         */
        int indexOf(Keys keys, int index) {
            // Every record of a type is written with the same instance
            if (this.keys != keys) {
                keyColumns = Arrays.stream(names(keys)).mapToInt(this::indexOf).toArray();
                this.keys = keys;
            }
            return keyColumns[index];
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return "group";
        }

        @Override
        public int depth() {
            return 1 + Arrays.stream(columns).mapToInt(ColumnNode::depth).max().orElse(0);
        }
    }
}
