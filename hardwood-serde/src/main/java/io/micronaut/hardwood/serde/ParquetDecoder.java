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
import dev.hardwood.row.PqBooleanList;
import dev.hardwood.row.PqDoubleList;
import dev.hardwood.row.PqFile;
import dev.hardwood.row.PqFloatList;
import dev.hardwood.row.PqIntList;
import dev.hardwood.row.PqList;
import dev.hardwood.row.PqLongList;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.PqVariant;
import dev.hardwood.row.StructAccessor;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.hardwood.serde.ColumnNode.Kind;
import io.micronaut.hardwood.serde.ColumnNode.Leaf;
import io.micronaut.hardwood.serde.ColumnNode.ListOf;
import io.micronaut.hardwood.serde.ColumnNode.MapOf;
import io.micronaut.hardwood.serde.ColumnNode.Struct;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareDecoder;
import io.micronaut.serde.exceptions.NullValueSerdeException;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads a record from a row that Hardwood has read. Every structure has a decoder of its own, because
 * Hardwood gives access to the values of a row in any order.
 *
 * <p>The type of the column in the file decides which values can be read from it. A number is read as a
 * type that holds every value of the column, and never as a smaller one.</p>
 */
@Internal
abstract class ParquetDecoder implements Decoder {

    /**
     * The size of the signed integers that a float and a double hold exactly.
     */
    private static final int FLOAT_BITS = 25;
    private static final int DOUBLE_BITS = 54;
    private static final int MAX_ZEROS = 10_000;
    private static final Map<Class<?>, Integer> KEY_BITS = Map.of(
        Byte.class, Byte.SIZE,
        Short.class, Short.SIZE,
        Integer.class, Integer.SIZE,
        Long.class, Long.SIZE,
        Float.class, FLOAT_BITS,
        Double.class, DOUBLE_BITS
    );

    private static final String A_BIG_INTEGER = "a BigInteger";
    private static final String AN_OBJECT = "an object";
    private static final String AN_ARRAY = "an array";

    private final RequiredColumns required;
    private final Documents documents;
    private final @Nullable ParquetDecoder parent;
    private final int maxDepth;
    private @Nullable String parentPath;

    private ParquetDecoder(ParquetDecoder parent) {
        this.required = parent.required;
        this.documents = parent.documents;
        this.parent = parent;
        this.maxDepth = parent.maxDepth;
        // The path of this structure is the one of the parent's current value
        this.parentPath = null;
    }

    private ParquetDecoder(RequiredColumns required, Documents documents, int maxDepth) {
        this.required = required;
        this.documents = documents;
        this.parent = null;
        this.maxDepth = maxDepth;
    }

    /**
     * A decoder for a record.
     *
     * @param row       The row
     * @param columns   The columns of the row
     * @param required  Checks that the file has the columns that a type needs
     * @param documents Reads the columns that hold documents
     * @return The decoder
     */
    static ParquetDecoder of(StructAccessor row, Struct columns, RequiredColumns required, Documents documents) {
        return of(row, columns, required, documents, ColumnNode.DEFAULT_MAX_DEPTH);
    }

    /**
     * A decoder for a record with an explicit nesting depth limit.
     *
     * @param row       The row
     * @param columns   The columns of the row
     * @param required  Checks that the file has the columns that a type needs
     * @param documents Reads the columns that hold documents
     * @param maxDepth  The maximum allowed nesting depth
     * @return The decoder
     */
    static ParquetDecoder of(StructAccessor row, Struct columns, RequiredColumns required, Documents documents, int maxDepth) {
        return new RootDecoder(row, columns, required, documents, null, maxDepth);
    }

    /**
     * A reusable root decoder for reading rows from one file.
     *
     * @param columns   The columns of the row
     * @param required  Checks that the file has the columns that a type needs
     * @param documents Reads the columns that hold documents
     * @param maxDepth  The maximum allowed nesting depth
     * @return The reusable root decoder
     */
    static RootDecoder root(Struct columns, RequiredColumns required, Documents documents, int maxDepth) {
        return new RootDecoder(null, columns, required, documents, null, maxDepth);
    }

    /**
     * @return The column of the current value
     */
    abstract ColumnNode column();

    /**
     * @return The path of the current value in the record, for error messages
     */
    abstract String path();

    abstract boolean isNull();

    abstract boolean booleanValue();

    abstract int intValue();

    abstract long longValue();

    abstract float floatValue();

    abstract double doubleValue();

    abstract String textValue();

    abstract byte[] binaryValue();

    /**
     * @return The current value as the Java type for the type of its column
     */
    abstract Object value();

    abstract StructAccessor structValue();

    abstract PqList listValue();

    abstract PqMap mapValue();

    /**
     * Move past the current value.
     */
    abstract void next();

    /**
     * @return Whether there are elements or fields that have not been read
     */
    abstract boolean hasUnread();

    /**
     * Move past all elements or fields.
     */
    abstract void skipUnread();

    /**
     * @return A decoder with the current value, which it keeps when this one or the row moves on
     */
    abstract ParquetDecoder copy();

    /**
     * @param struct The columns of the current value
     * @param type   The type it is read as
     * @return A decoder for the fields of the current value
     */
    ParquetDecoder structDecoder(Struct struct, Argument<?> type) {
        return new StructDecoder(this, structValue(), struct, type);
    }

    /**
     * @return The path of the structure that this decoder reads
     */
    final String parentPath() {
        if (parentPath != null) {
            return parentPath;
        }
        return parent == null ? "" : parent.path();
    }

    LocalDate decodeDate() throws IOException {
        return (LocalDate) value(Kind.DATE, "a date");
    }

    LocalTime decodeTime() throws IOException {
        return (LocalTime) value(Kind.TIME, "a time");
    }

    LocalDateTime decodeLocalDateTime() throws IOException {
        return (LocalDateTime) value(Kind.LOCAL_DATE_TIME, "a local timestamp");
    }

    Instant decodeInstant() throws IOException {
        return (Instant) value(Kind.INSTANT, "an instant");
    }

    UUID decodeUuid() throws IOException {
        return (UUID) value(Kind.UUID, "a UUID");
    }

    PqFile decodeFile() throws IOException {
        requireValue("a file reference");
        if (!(column() instanceof Struct struct) || !struct.file) {
            throw mismatch("a file reference");
        }
        PqFile value = (PqFile) value();
        next();
        return value;
    }

    @Override
    public final boolean decodeNull() {
        if (isNull() || column() instanceof Leaf leaf && leaf.kind() == Kind.VARIANT && ((PqVariant) value()).isNull()) {
            next();
            return true;
        }
        return false;
    }

    @Override
    public final boolean decodeBoolean() throws IOException {
        require(Kind.BOOLEAN, "a boolean");
        boolean value = booleanValue();
        next();
        return value;
    }

    @Override
    public final byte decodeByte() throws IOException {
        long value = decodeInteger(Byte.SIZE, "a byte");
        if (value != (byte) value) {
            throw outOfRange(value, "a byte");
        }
        return (byte) value;
    }

    @Override
    public final short decodeShort() throws IOException {
        long value = decodeInteger(Short.SIZE, "a short");
        if (value != (short) value) {
            throw outOfRange(value, "a short");
        }
        return (short) value;
    }

    @Override
    public final int decodeInt() throws IOException {
        return (int) decodeInteger(Integer.SIZE, "an int");
    }

    @Override
    public final long decodeLong() throws IOException {
        return decodeInteger(Long.SIZE, "a long");
    }

    private long decodeInteger(int bits, String target) throws IOException {
        Leaf leaf = leaf(target);
        if (leaf.bits() == 0 || leaf.bits() > bits) {
            throw mismatch(target);
        }
        long value = integerValue(leaf);
        next();
        return value;
    }

    private long integerValue(Leaf leaf) {
        if (leaf.kind() == Kind.LONG) {
            return longValue();
        }
        return leaf.bits() > Integer.SIZE ? Integer.toUnsignedLong(intValue()) : intValue();
    }

    @Override
    public final float decodeFloat() throws IOException {
        Leaf leaf = leaf("a float");
        float value;
        if (leaf.kind() == Kind.FLOAT) {
            value = floatValue();
        } else if (leaf.bits() > 0 && leaf.bits() <= FLOAT_BITS) {
            value = integerValue(leaf);
        } else {
            throw mismatch("a float");
        }
        next();
        return value;
    }

    @Override
    public final double decodeDouble() throws IOException {
        Leaf leaf = leaf("a double");
        double value;
        if (leaf.kind() == Kind.DOUBLE) {
            value = doubleValue();
        } else if (leaf.kind() == Kind.FLOAT) {
            value = floatValue();
        } else if (leaf.bits() > 0 && leaf.bits() <= DOUBLE_BITS) {
            value = integerValue(leaf);
        } else {
            throw mismatch("a double");
        }
        next();
        return value;
    }

    /**
     * A few characters are enough for a number with billions of digits before or after the point, and
     * {@link BigDecimal#toBigIntegerExact()} would need minutes for it.
     *
     * @param value A number
     * @return The same number
     * @throws ArithmeticException if it is a fraction or too large
     */
    static BigInteger toBigInteger(BigDecimal value) {
        if (value.signum() == 0) {
            return BigInteger.ZERO;
        }
        if (value.scale() < -MAX_ZEROS || value.scale() >= value.precision()) {
            throw new ArithmeticException("Too large, or smaller than one");
        }
        return value.toBigIntegerExact();
    }

    @Override
    public final BigInteger decodeBigInteger() throws IOException {
        Leaf leaf = leaf(A_BIG_INTEGER);
        BigInteger value;
        if (leaf.kind() == Kind.DECIMAL) {
            BigDecimal decimal = (BigDecimal) value();
            try {
                value = toBigInteger(decimal);
            } catch (ArithmeticException e) {
                throw outOfRange(decimal, A_BIG_INTEGER);
            }
        } else if (leaf.bits() > 0) {
            value = bigIntegerValue(leaf);
        } else {
            throw mismatch(A_BIG_INTEGER);
        }
        next();
        return value;
    }

    private BigInteger bigIntegerValue(Leaf leaf) {
        return leaf.bits() > Long.SIZE ? new BigInteger(Long.toUnsignedString(longValue())) : BigInteger.valueOf(integerValue(leaf));
    }

    @Override
    public final BigDecimal decodeBigDecimal() throws IOException {
        Leaf leaf = leaf("a BigDecimal");
        BigDecimal value;
        if (leaf.kind() == Kind.DECIMAL) {
            value = (BigDecimal) value();
        } else if (leaf.bits() > 0) {
            value = new BigDecimal(bigIntegerValue(leaf));
        } else {
            throw mismatch("a BigDecimal");
        }
        next();
        return value;
    }

    @Override
    public final Number decodeNumber() throws IOException {
        Leaf leaf = leaf("a number");
        if (leaf.bits() == 0 && leaf.kind() != Kind.FLOAT && leaf.kind() != Kind.DOUBLE && leaf.kind() != Kind.DECIMAL) {
            throw mismatch("a number");
        }
        Number value = (Number) leafValue(leaf);
        next();
        return value;
    }

    @Override
    public final String decodeString() throws IOException {
        if (!leaf("text").isText()) {
            throw mismatch("text");
        }
        String value = textValue();
        next();
        return value;
    }

    @Override
    public final char decodeChar() throws IOException {
        String text = decodeString();
        if (text.length() != 1) {
            throw new SerdeException("Cannot read a char from text of the length " + text.length());
        }
        return text.charAt(0);
    }

    @Override
    public final byte[] decodeBinary() throws IOException {
        require(Kind.BINARY, "binary data");
        byte[] value = binaryValue();
        next();
        return value;
    }

    @Override
    public final Decoder decodeObject(Argument<?> type) throws IOException {
        requireValue(AN_OBJECT);
        if (isDocument()) {
            JsonNode document = document();
            if (!document.isObject()) {
                throw mismatch(AN_OBJECT);
            }
            Decoder decoder = documents.decoder(document, path(), isVariant()).decodeObject(type);
            next();
            return decoder;
        }
        ParquetDecoder decoder = switch (column()) {
            case Struct struct -> {
                requireNames(struct, type);
                yield structDecoder(struct, type);
            }
            case MapOf map -> {
                MapDecoder entries = new MapDecoder(this, mapValue(), map, type, DistinctKeys.keyType(type));
                requireKeys(map, entries, type);
                yield entries;
            }
            default -> throw mismatch(AN_OBJECT);
        };
        next();
        return decoder;
    }

    /**
     * Numeric keys follow the same rules as other numbers: the type has to hold every key of the column, and
     * text is not a number.
     */
    private void requireKeys(MapOf map, MapDecoder entries, Argument<?> mapType) throws SerdeException {
        if (!(map.key() instanceof Leaf key)) {
            return;
        }
        Class<?> type = DistinctKeys.keyType(mapType);
        if (!Number.class.isAssignableFrom(type)) {
            // A date and a UUID have only one text each, but not if they were written as text
            boolean single = key.kind() == Kind.DATE && type == LocalDate.class || key.kind() == Kind.UUID && type == UUID.class;
            if (!single) {
                requireDistinct(mapType, entries::names);
            }
            return;
        }
        Integer bits = KEY_BITS.get(type);
        boolean fits = !key.isText() && (bits == null || switch (key.kind()) {
            case FLOAT -> type == Float.class || type == Double.class;
            case DOUBLE -> type == Double.class;
            default -> key.bits() > 0 && key.bits() <= bits;
        });
        if (!fits) {
            throw new SerdeException("Cannot read keys of the type " + type.getSimpleName() + " from the map in the column ["
                + path() + "], which has keys of the type " + key.description());
        }
        // A BigDecimal has no negative zero, for example
        if (bits == null || DistinctKeys.isZeroUnsigned(mapType)) {
            requireDistinct(mapType, entries::names);
        }
    }

    /**
     * The keys of a group that is read as a map are the names of its columns.
     */
    private void requireNames(Struct struct, Argument<?> type) throws SerdeException {
        Class<?> keyType = DistinctKeys.keyType(type);
        if (Number.class.isAssignableFrom(keyType)) {
            throw new SerdeException("Cannot read keys of the type " + keyType.getSimpleName() + " from the names in " + place());
        }
        requireDistinct(type, () -> Arrays.stream(struct.columns).map(ColumnNode::name).toArray(String[]::new));
    }

    private void requireDistinct(Argument<?> type, KeyNames names) throws SerdeException {
        DistinctKeys keys = DistinctKeys.of(required.registry().getConversionService(), type, place());
        if (keys != null) {
            for (String name : names.get()) {
                keys.add(name);
            }
        }
    }

    private String place() {
        return path().isEmpty() ? "the file" : "the column [" + path() + "]";
    }

    @Override
    public final Decoder decodeArray(Argument<?> type) throws IOException {
        requireValue(AN_ARRAY);
        if (isDocument()) {
            JsonNode document = document();
            if (!document.isArray()) {
                throw mismatch(AN_ARRAY);
            }
            Decoder decoder = documents.decoder(document, path(), isVariant()).decodeArray(type);
            next();
            return decoder;
        }
        if (!(column() instanceof ListOf list)) {
            throw mismatch(AN_ARRAY);
        }
        ListDecoder decoder = new ListDecoder(this, listValue(), list);
        next();
        return decoder;
    }

    @Override
    public boolean hasNextArrayValue() {
        return false;
    }

    @Override
    public @Nullable String decodeKey() throws IOException {
        throw new SerdeException("The column [" + path() + "] is not open for reading its keys");
    }

    @Override
    public final @Nullable Object decodeArbitrary() throws IOException {
        return decodeAny(false, 0);
    }

    private boolean isDocument() {
        return column() instanceof Leaf leaf && (leaf.kind() == Kind.JSON || leaf.kind() == Kind.VARIANT);
    }

    /**
     * @return The tree of the current value, which is a document
     */
    private JsonNode document() throws IOException {
        return isVariant() ? documents.tree((PqVariant) value()) : documents.parse(textValue(), path());
    }

    private boolean isVariant() {
        return column() instanceof Leaf leaf && leaf.kind() == Kind.VARIANT;
    }

    @Override
    public final JsonNode decodeNode() throws IOException {
        if (!isNull() && isDocument()) {
            JsonNode document = document();
            next();
            return document;
        }
        Object value = decodeAny(true, 0);
        return value == null ? JsonNode.nullNode() : JsonNode.from(value);
    }

    private @Nullable Object decodeAny(boolean json, int depth) throws IOException {
        if (depth > maxDepth) {
            throw new SerdeException("Maximum nesting depth of " + maxDepth + " exceeded");
        }
        if (decodeNull()) {
            return null;
        }
        if (column() instanceof Leaf leaf) {
            return decodeAnyLeaf(leaf, json);
        }
        if (column() instanceof ListOf) {
            ParquetDecoder elements = (ParquetDecoder) decodeArray();
            List<@Nullable Object> list = new ArrayList<>();
            while (elements.hasNextArrayValue()) {
                list.add(elements.decodeAny(json, depth + 1));
            }
            return list;
        }
        ParquetDecoder values = (ParquetDecoder) decodeObject();
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        for (String key = values.decodeKey(); key != null; key = values.decodeKey()) {
            map.put(key, values.decodeAny(json, depth + 1));
        }
        return map;
    }

    private @Nullable Object decodeAnyLeaf(Leaf leaf, boolean json) throws IOException {
        if (leaf.kind() == Kind.UNSUPPORTED) {
            throw mismatch("a value");
        }
        if (leaf.kind() == Kind.VARIANT || json && leaf.kind() == Kind.JSON) {
            Object value = documents.decoder(document(), path(), isVariant()).decodeArbitrary();
            next();
            return value;
        }
        Object value = leafValue(leaf);
        next();
        if (!json || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        return value instanceof byte[] bytes ? Base64.getEncoder().encodeToString(bytes) : value.toString();
    }

    private Object leafValue(Leaf leaf) {
        if (leaf.bits() > Long.SIZE) {
            return bigIntegerValue(leaf);
        }
        if (leaf.bits() > Integer.SIZE) {
            return integerValue(leaf);
        }
        return leaf.bits() > 0 ? intValue() : value();
    }

    @Override
    public final Decoder decodeBuffer() {
        ParquetDecoder copy = copy();
        copy.parentPath = parentPath();
        next();
        return copy;
    }

    @Override
    public final void skipValue() {
        next();
    }

    @Override
    public final void finishStructure(boolean consumeLeftElements) {
        if (consumeLeftElements) {
            skipUnread();
        } else if (hasUnread()) {
            throw new IllegalStateException("Not all elements of the column [" + parentPath() + "] have been read");
        }
    }

    @Override
    public final IOException createDeserializationException(String message, @Nullable Object invalidValue) {
        return new SerdeException(message + ", in the column [" + path() + "]");
    }

    private Object value(Kind kind, String target) throws SerdeException {
        require(kind, target);
        Object value = value();
        next();
        return value;
    }

    private void require(Kind kind, String target) throws SerdeException {
        if (leaf(target).kind() != kind) {
            throw mismatch(target);
        }
    }

    private Leaf leaf(String target) throws SerdeException {
        requireValue(target);
        if (column() instanceof Leaf leaf) {
            return leaf;
        }
        throw mismatch(target);
    }

    private void requireValue(String target) throws SerdeException {
        if (isNull()) {
            throw NullValueSerdeException.unexpectedToken(target + " in the column [" + path() + "]", "NULL");
        }
    }

    private SerdeException mismatch(String target) {
        return new SerdeException("Cannot read " + target + " from the column [" + path() + "] of the type " + column().description());
    }

    private SerdeException outOfRange(Number value, String target) {
        return new SerdeException("Cannot read the value " + value + " of a column of the type " + column().description() + " as " + target);
    }

    /**
     * Reads the fields of a struct.
     */
    private static class StructDecoder extends ParquetDecoder implements KeysAwareDecoder {
        private final StructAccessor struct;
        private final Struct node;
        private final Argument<?> type;
        private final int size;
        private int index = -1;
        private boolean unknownKey;
        private boolean valueLeft;

        StructDecoder(ParquetDecoder parent, StructAccessor struct, Struct node, Argument<?> type) {
            super(parent);
            this.struct = struct;
            this.node = node;
            this.type = type;
            this.size = node.columns.length;
        }

        @Override
        public int decodeKey(Keys keys) throws IOException {
            if (!node.isBound(keys)) {
                super.required.check(type, keys, node, parentPath());
                node.bind(keys);
            }
            if (!moveOn()) {
                return MATCH_END_OBJECT;
            }
            int key = node.keyOf(keys, index);
            unknownKey = key < 0;
            return unknownKey ? MATCH_UNKNOWN_NAME : key;
        }

        @Override
        public @Nullable String decodeKey() {
            if (unknownKey) {
                unknownKey = false;
                return column().name();
            }
            return moveOn() ? column().name() : null;
        }

        private boolean moveOn() {
            if (index < size) {
                index++;
            }
            valueLeft = index < size;
            return valueLeft;
        }

        @Override
        ColumnNode column() {
            return node.columns[index];
        }

        @Override
        String path() {
            return RequiredColumns.path(parentPath(), index < 0 || index >= size ? "" : column().name());
        }

        @Override
        boolean isNull() {
            return struct.isNull(index);
        }

        @Override
        boolean booleanValue() {
            return struct.getBoolean(index);
        }

        @Override
        int intValue() {
            return struct.getInt(index);
        }

        @Override
        long longValue() {
            return struct.getLong(index);
        }

        @Override
        float floatValue() {
            return struct.getFloat(index);
        }

        @Override
        double doubleValue() {
            return struct.getDouble(index);
        }

        @Override
        String textValue() {
            return struct.getString(index);
        }

        @Override
        byte[] binaryValue() {
            return struct.getBinary(index);
        }

        @Override
        Object value() {
            return struct.getValue(index);
        }

        @Override
        StructAccessor structValue() {
            return struct.getStruct(index);
        }

        @Override
        PqList listValue() {
            return struct.getList(index);
        }

        @Override
        PqMap mapValue() {
            return struct.getMap(index);
        }

        @Override
        void next() {
            // The next key moves on
            valueLeft = false;
        }

        @Override
        boolean hasUnread() {
            return valueLeft || index + 1 < size;
        }

        @Override
        void skipUnread() {
            index = size;
            valueLeft = false;
            unknownKey = false;
        }

        @Override
        ParquetDecoder copy() {
            StructDecoder copy;
            if (struct instanceof RowReader) {
                @Nullable Object[] value = {CapturedDecoder.capture(struct, column(), index)};
                copy = new CapturedDecoder(this, struct, node, type, value, index);
            } else {
                // Hardwood keeps the row of a nested value
                copy = new StructDecoder(this, struct, node, type);
            }
            copy.index = index;
            return copy;
        }
    }

    /**
     * Reads fields of a row that Hardwood has moved on from.
     */
    private static final class CapturedDecoder extends StructDecoder {
        private final @Nullable Object[] values;
        private final int first;

        /**
         * @param parent The decoder that the values are from
         * @param row    The row
         * @param node   The columns of the row
         * @param type   The type the row is read as
         * @param values The values of all columns, or of one
         * @param first  The index of the column with the first value
         */
        CapturedDecoder(ParquetDecoder parent, StructAccessor row, Struct node, Argument<?> type, @Nullable Object[] values, int first) {
            super(parent, row, node, type);
            this.values = values;
            this.first = first;
        }

        /**
         * @param row    The row
         * @param column The column
         * @param index  The index of the column
         * @return The value that the methods below return
         */
        static @Nullable Object capture(StructAccessor row, ColumnNode column, int index) {
            if (row.isNull(index)) {
                return null;
            }
            return switch (column) {
                case Struct group when group.file -> new CapturedFile(row.getStruct(index), row.getValue(index));
                case Struct ignored -> row.getStruct(index);
                case ListOf ignored -> row.getList(index);
                case MapOf ignored -> row.getMap(index);
                case Leaf leaf -> switch (leaf.kind()) {
                    case BOOLEAN -> row.getBoolean(index);
                    case INT -> row.getInt(index);
                    case LONG -> row.getLong(index);
                    case FLOAT -> row.getFloat(index);
                    case DOUBLE -> row.getDouble(index);
                    case TEXT, JSON -> row.getString(index);
                    case BINARY -> row.getBinary(index);
                    // It is refused when it is read
                    case UNSUPPORTED -> leaf;
                    default -> row.getValue(index);
                };
            };
        }

        /**
         * @param row  The row
         * @param node The columns of the row
         * @return The values of all columns
         */
        static @Nullable Object[] capture(StructAccessor row, Struct node) {
            @Nullable Object[] values = new Object[node.columns.length];
            for (int i = 0; i < values.length; i++) {
                values[i] = capture(row, node.columns[i], i);
            }
            return values;
        }

        @Override
        boolean isNull() {
            return values[super.index - first] == null;
        }

        @Override
        Object value() {
            Object value = Objects.requireNonNull(values[super.index - first]);
            return value instanceof CapturedFile captured ? captured.file() : value;
        }

        @Override
        boolean booleanValue() {
            return (Boolean) value();
        }

        @Override
        int intValue() {
            return (Integer) value();
        }

        @Override
        long longValue() {
            return (Long) value();
        }

        @Override
        float floatValue() {
            return (Float) value();
        }

        @Override
        double doubleValue() {
            return (Double) value();
        }

        @Override
        String textValue() {
            return value() instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : (String) value();
        }

        @Override
        byte[] binaryValue() {
            return ((byte[]) value()).clone();
        }

        @Override
        StructAccessor structValue() {
            return values[super.index - first] instanceof CapturedFile captured ? captured.struct() : (StructAccessor) value();
        }

        @Override
        PqList listValue() {
            return (PqList) value();
        }

        @Override
        PqMap mapValue() {
            return (PqMap) value();
        }

        @Override
        ParquetDecoder copy() {
            CapturedDecoder copy = new CapturedDecoder(this, super.struct, super.node, super.type, values, first);
            ((StructDecoder) copy).index = super.index;
            return copy;
        }
    }

    /**
     * A file reference, which can also be read as an object with the columns of its group.
     *
     * @param struct The columns
     * @param file   The reference
     */
    private record CapturedFile(StructAccessor struct, Object file) {
    }

    /**
     * Reads the elements of a list.
     */
    private static final class ListDecoder extends ParquetDecoder {
        private final PqList list;
        private final ListOf node;
        private final int size;
        private int index;
        // Views of the list that do not box its elements
        private @Nullable PqBooleanList booleans;
        private @Nullable PqIntList ints;
        private @Nullable PqLongList longs;
        private @Nullable PqFloatList floats;
        private @Nullable PqDoubleList doubles;
        private @Nullable List<String> strings;
        private @Nullable List<byte[]> binaries;

        ListDecoder(ParquetDecoder parent, PqList list, ListOf node) {
            super(parent);
            this.list = list;
            this.node = node;
            this.size = list.size();
        }

        @Override
        public boolean hasNextArrayValue() {
            return index < size;
        }

        @Override
        ColumnNode column() {
            return node.element();
        }

        @Override
        String path() {
            return parentPath();
        }

        @Override
        boolean isNull() {
            return list.isNull(index);
        }

        @Override
        boolean booleanValue() {
            if (booleans == null) {
                booleans = list.booleans();
            }
            return booleans.get(index);
        }

        @Override
        int intValue() {
            if (ints == null) {
                ints = list.ints();
            }
            return ints.get(index);
        }

        @Override
        long longValue() {
            if (longs == null) {
                longs = list.longs();
            }
            return longs.get(index);
        }

        @Override
        float floatValue() {
            if (floats == null) {
                floats = list.floats();
            }
            return floats.get(index);
        }

        @Override
        double doubleValue() {
            if (doubles == null) {
                doubles = list.doubles();
            }
            return doubles.get(index);
        }

        @Override
        String textValue() {
            if (strings == null) {
                strings = list.strings();
            }
            return strings.get(index);
        }

        @Override
        byte[] binaryValue() {
            if (binaries == null) {
                binaries = list.binaries();
            }
            return binaries.get(index);
        }

        @Override
        Object value() {
            return list.get(index);
        }

        @Override
        StructAccessor structValue() {
            return (StructAccessor) list.getRaw(index);
        }

        @Override
        PqList listValue() {
            return (PqList) list.get(index);
        }

        @Override
        PqMap mapValue() {
            return (PqMap) list.get(index);
        }

        @Override
        void next() {
            index++;
        }

        @Override
        boolean hasUnread() {
            return index < size;
        }

        @Override
        void skipUnread() {
            index = size;
        }

        @Override
        ParquetDecoder copy() {
            ListDecoder copy = new ListDecoder(this, list, node);
            copy.index = index;
            return copy;
        }
    }

    /**
     * Reads the entries of a map. Micronaut Serialization converts a key from text.
     */
    private static final class MapDecoder extends ParquetDecoder implements KeysAwareDecoder {
        private final List<PqMap.Entry> entries;
        private final PqMap map;
        private final MapOf node;
        private final Argument<?> type;
        private final Class<?> keyType;
        private int index = -1;
        private boolean unknownKey;
        private boolean valueLeft;
        private String @Nullable [] cachedKeys;

        MapDecoder(ParquetDecoder parent, PqMap map, MapOf node, Argument<?> type, Class<?> keyType) {
            super(parent);
            this.map = map;
            this.entries = map.getEntries();
            this.node = node;
            this.type = type;
            this.keyType = keyType;
        }

        @Override
        public int decodeKey(Keys keys) throws IOException {
            if (index < 0) {
                super.required.check(type, keys, CollectionUtils.setOf(names()), parentPath());
            }
            if (!moveOn()) {
                return MATCH_END_OBJECT;
            }
            int key = keys.indexOf(currentKey());
            unknownKey = key == Keys.UNKNOWN_KEY;
            return unknownKey ? MATCH_UNKNOWN_NAME : key;
        }

        @Override
        public @Nullable String decodeKey() throws IOException {
            if (unknownKey) {
                unknownKey = false;
                return currentKey();
            }
            return moveOn() ? currentKey() : null;
        }

        /**
         * @return The text of every key
         */
        String[] names() throws SerdeException {
            String[] names = cachedKeys;
            if (names == null) {
                names = new String[entries.size()];
                for (int i = 0; i < names.length; i++) {
                    names[i] = key(entries.get(i));
                }
                cachedKeys = names;
            }
            return names;
        }

        private String currentKey() throws SerdeException {
            String[] names = cachedKeys;
            return names == null ? key(entry()) : names[index];
        }

        private boolean moveOn() {
            if (index < entries.size()) {
                index++;
            }
            valueLeft = index < entries.size();
            return valueLeft;
        }

        private String key(PqMap.Entry entry) throws SerdeException {
            if (!(node.key() instanceof Leaf key) || key.kind() == Kind.UNSUPPORTED || key.kind() == Kind.BINARY && !key.isText()) {
                throw new SerdeException("The map in the column [" + path() + "] has keys of the type " + node.key().description() + ", which cannot be read");
            }
            if (key.isText()) {
                return entry.getStringKey();
            }
            if (key.kind() == Kind.FLOAT && keyType == Double.class) {
                // The text of a float is the shortest one for a float, but another double
                return Double.toString(((Number) entry.getKey()).doubleValue());
            }
            if (key.bits() == 0) {
                return entry.getKey().toString();
            }
            if (key.kind() == Kind.LONG) {
                return key.bits() > Long.SIZE ? Long.toUnsignedString(entry.getLongKey()) : Long.toString(entry.getLongKey());
            }
            return key.bits() > Integer.SIZE ? Integer.toUnsignedString(entry.getIntKey()) : Integer.toString(entry.getIntKey());
        }

        private PqMap.Entry entry() {
            return entries.get(index);
        }

        @Override
        ColumnNode column() {
            return node.value();
        }

        @Override
        String path() {
            return parentPath();
        }

        @Override
        boolean isNull() {
            return entry().isValueNull();
        }

        @Override
        boolean booleanValue() {
            return entry().getBooleanValue();
        }

        @Override
        int intValue() {
            return entry().getIntValue();
        }

        @Override
        long longValue() {
            return entry().getLongValue();
        }

        @Override
        float floatValue() {
            return entry().getFloatValue();
        }

        @Override
        double doubleValue() {
            return entry().getDoubleValue();
        }

        @Override
        String textValue() {
            return entry().getStringValue();
        }

        @Override
        byte[] binaryValue() {
            return entry().getBinaryValue();
        }

        @Override
        Object value() {
            return entry().getValue();
        }

        @Override
        StructAccessor structValue() {
            return entry().getStructValue();
        }

        @Override
        PqList listValue() {
            return entry().getListValue();
        }

        @Override
        PqMap mapValue() {
            return entry().getMapValue();
        }

        @Override
        void next() {
            // The next key moves on
            valueLeft = false;
        }

        @Override
        boolean hasUnread() {
            return valueLeft || index + 1 < entries.size();
        }

        @Override
        void skipUnread() {
            index = entries.size();
            valueLeft = false;
            unknownKey = false;
        }

        @Override
        ParquetDecoder copy() {
            MapDecoder copy = new MapDecoder(this, map, node, type, keyType);
            copy.index = index;
            return copy;
        }
    }

    /**
     * Holds a single value, the record.
     */
    static final class RootDecoder extends ParquetDecoder {
        private @Nullable StructAccessor row;
        private final Struct node;
        // Set once the record has to outlast the row
        private final @Nullable Object @Nullable [] values;

        RootDecoder(@Nullable StructAccessor row, Struct node, RequiredColumns required, Documents documents,
                    @Nullable Object @Nullable [] values, int maxDepth) {
            super(required, documents, maxDepth);
            this.row = row;
            this.node = node;
            this.values = values;
        }

        RootDecoder reset(StructAccessor row) {
            this.row = row;
            return this;
        }

        @Override
        ColumnNode column() {
            return node;
        }

        @Override
        String path() {
            return "";
        }

        @Override
        boolean isNull() {
            return false;
        }

        @Override
        boolean booleanValue() {
            throw notScalar();
        }

        @Override
        int intValue() {
            throw notScalar();
        }

        @Override
        long longValue() {
            throw notScalar();
        }

        @Override
        float floatValue() {
            throw notScalar();
        }

        @Override
        double doubleValue() {
            throw notScalar();
        }

        @Override
        String textValue() {
            throw notScalar();
        }

        @Override
        byte[] binaryValue() {
            throw notScalar();
        }

        @Override
        Object value() {
            throw notScalar();
        }

        @Override
        StructAccessor structValue() {
            return Objects.requireNonNull(row);
        }

        @Override
        PqList listValue() {
            throw notScalar();
        }

        @Override
        PqMap mapValue() {
            throw notScalar();
        }

        private static IllegalStateException notScalar() {
            // The type of the column is checked before its value is read
            return new IllegalStateException("A record is a group");
        }

        @Override
        ParquetDecoder structDecoder(Struct struct, Argument<?> type) {
            StructAccessor current = Objects.requireNonNull(row);
            return values == null ? new StructDecoder(this, current, struct, type) : new CapturedDecoder(this, current, struct, type, values, 0);
        }

        @Override
        void next() {
            // There is only one
        }

        @Override
        boolean hasUnread() {
            return false;
        }

        @Override
        void skipUnread() {
            // The record is not an element of anything
        }

        @Override
        ParquetDecoder copy() {
            StructAccessor current = Objects.requireNonNull(row);
            return values == null ? new RootDecoder(current, node, super.required, super.documents, CapturedDecoder.capture(current, node), super.maxDepth) : this;
        }
    }

    /**
     * Reads the keys of a map only when they have to be compared.
     */
    @FunctionalInterface
    private interface KeyNames {
        String[] get() throws SerdeException;
    }
}
