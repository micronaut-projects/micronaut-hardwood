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
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.schema.SchemaNode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A schema node with what the encoder and the decoder need of it resolved once. It is not thread safe,
 * because a struct remembers the keys it was last written or read with.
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
            return new Leaf(primitive.name(), Kind.of(primitive), primitive.type(), unit(primitive.logicalType()), bits(primitive), description(primitive), isText(primitive));
        }
        SchemaNode.GroupNode group = (SchemaNode.GroupNode) schema;
        if (group.isVariant()) {
            return new Leaf(group.name(), Kind.VARIANT, PhysicalType.BYTE_ARRAY, null, 0, "VARIANT", false);
        }
        SchemaNode element = group.getListElement();
        if (element != null) {
            return new ListOf(group.name(), of(element, depth + 1, maxDepth));
        }
        SchemaNode key = group.getMapKey();
        SchemaNode value = group.getMapValue();
        if (key != null && value != null) {
            return new MapOf(group.name(), of(key, depth + 1, maxDepth), of(value, depth + 1, maxDepth));
        }
        return new Struct(group, column -> true, depth, maxDepth);
    }

    private static int bits(SchemaNode.PrimitiveNode node) {
        if (node.logicalType() instanceof LogicalType.IntType type) {
            return type.isSigned() ? type.bitWidth() : type.bitWidth() + 1;
        }
        return switch (Kind.of(node)) {
            case INT -> Integer.SIZE;
            case LONG -> Long.SIZE;
            default -> 0;
        };
    }

    private static String description(SchemaNode.PrimitiveNode node) {
        if (node.logicalType() instanceof LogicalType.IntType type) {
            return "INT(" + type.bitWidth() + (type.isSigned() ? ")" : ", unsigned)");
        }
        Kind kind = Kind.of(node);
        if (kind != Kind.UNSUPPORTED && !(kind == Kind.BINARY && node.logicalType() != null)) {
            return kind.name();
        }
        return node.logicalType() == null ? node.type().name() : node.logicalType().toString();
    }

    /**
     * Old writers do not mark text as such.
     */
    private static boolean isText(SchemaNode.PrimitiveNode node) {
        return switch (Kind.of(node)) {
            case TEXT, JSON -> true;
            case BINARY -> node.type() == PhysicalType.BYTE_ARRAY && node.logicalType() == null;
            default -> false;
        };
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
        BOOLEAN, INT, LONG, FLOAT, DOUBLE, TEXT, JSON, BINARY, DATE, TIME, INSTANT, LOCAL_DATE_TIME, DECIMAL, UUID, VARIANT, UNSUPPORTED;

        private static Kind of(SchemaNode.PrimitiveNode node) {
            return switch (node.logicalType()) {
                case LogicalType.StringType ignored -> TEXT;
                case LogicalType.EnumType ignored -> TEXT;
                case LogicalType.JsonType ignored -> JSON;
                case LogicalType.BsonType ignored -> BINARY;
                case LogicalType.GeometryType ignored -> BINARY;
                case LogicalType.GeographyType ignored -> BINARY;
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
                // Only old writers produce it, always for timestamps
                case INT96 -> INSTANT;
            };
        }
    }

    /**
     * A column that holds a single value.
     *
     * @param name        The name
     * @param kind        The values it takes
     * @param type        How the values are stored
     * @param unit        The unit of a time or timestamp
     * @param bits        The size of the smallest signed integer that holds every value of the column, or
     *                    0 if it does not hold integers
     * @param description A description of the type
     * @param isText      Whether the values can be read as text
     */
    record Leaf(String name, Kind kind, PhysicalType type, LogicalType.@Nullable TimeUnit unit, int bits, String description, boolean isText) implements ColumnNode {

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
        /**
         * The names of the columns that were not selected.
         */
        final List<String> unread;
        /**
         * Whether the group is a reference to a file.
         */
        final boolean file;
        private final String name;
        private final Map<String, Integer> indexes;
        private @Nullable Keys keys;
        private int[] keyColumns = new int[0];
        private int[] columnKeys = new int[0];

        /**
         * @param group    The group
         * @param selected Selects the columns by name
         * @throws SerdeException if the schema exceeds the default maximum nesting depth
         */
        Struct(SchemaNode.GroupNode group, Predicate<String> selected) throws SerdeException {
            this(group, selected, 0, DEFAULT_MAX_DEPTH);
        }

        /**
         * @param group    The group
         * @param selected Selects the columns by name
         * @param depth    The current nesting depth
         * @param maxDepth The maximum allowed nesting depth
         * @throws SerdeException if the schema exceeds {@code maxDepth}
         */
        Struct(SchemaNode.GroupNode group, Predicate<String> selected, int depth, int maxDepth) throws SerdeException {
            this.name = group.name();
            this.file = group.isFile();
            List<ColumnNode> included = new java.util.ArrayList<>();
            List<String> excluded = new java.util.ArrayList<>();
            for (SchemaNode child : group.children()) {
                if (selected.test(child.name())) {
                    included.add(column(child, depth + 1, maxDepth));
                } else {
                    excluded.add(child.name());
                }
            }
            this.columns = included.toArray(ColumnNode[]::new);
            this.unread = List.copyOf(excluded);
            this.indexes = CollectionUtils.newHashMap(columns.length);
            for (int i = 0; i < columns.length; i++) {
                indexes.put(columns[i].name(), i);
            }
        }

        /**
         * Old writers do not mark a list as such, and repeat the field instead.
         */
        private static ColumnNode column(SchemaNode schema, int depth, int maxDepth) throws SerdeException {
            ColumnNode column = of(schema, depth, maxDepth);
            return schema.repetitionType() == RepetitionType.REPEATED ? new ListOf(schema.name(), column) : column;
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
         * Whether there is a column.
         *
         * @param column     The column name
         * @param ignoreCase Whether the case of the name matters
         * @return True if there is
         */
        boolean has(String column, boolean ignoreCase) {
            return indexes.containsKey(column) || ignoreCase && indexes.keySet().stream().anyMatch(column::equalsIgnoreCase);
        }

        /**
         * The index of a column.
         *
         * @param keys  The keys of the type that is written
         * @param index The index of the key
         * @return The index, or a negative value if there is no such column
         */
        int indexOf(Keys keys, int index) {
            bind(keys);
            return keyColumns[index];
        }

        /**
         * The index of the key for a column.
         *
         * @param keys   The keys of the type that is read
         * @param column The index of the column
         * @return The index, or a negative value if there is no such key
         */
        int keyOf(Keys keys, int column) {
            bind(keys);
            return columnKeys[column];
        }

        /**
         * Whether the columns for a set of keys are known. Every record of a type is written and read with
         * the same instance.
         *
         * @param keys The keys
         * @return Whether they are the ones that were used last
         */
        boolean isBound(Keys keys) {
            return this.keys == keys;
        }

        void bind(Keys keys) {
            if (isBound(keys)) {
                return;
            }
            keyColumns = Arrays.stream(names(keys)).mapToInt(this::indexOf).toArray();
            columnKeys = Arrays.stream(columns).mapToInt(column -> keys.indexOf(column.name())).toArray();
            this.keys = keys;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return file ? "FILE" : "group";
        }

        @Override
        public int depth() {
            return 1 + Arrays.stream(columns).mapToInt(ColumnNode::depth).max().orElse(0);
        }
    }
}
