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

import dev.hardwood.row.PqBooleanList;
import dev.hardwood.row.PqDoubleList;
import dev.hardwood.row.PqFloatList;
import dev.hardwood.row.PqIntList;
import dev.hardwood.row.PqList;
import dev.hardwood.row.PqLongList;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.StructAccessor;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private static final Map<Class<?>, Integer> KEY_BITS = Map.of(Byte.class, Byte.SIZE, Short.class, Short.SIZE, Integer.class, Integer.SIZE, Long.class, Long.SIZE);

    private final RequiredColumns required;

    private ParquetDecoder(RequiredColumns required) {
        this.required = required;
    }

    /**
     * A decoder for a record.
     *
     * @param row      The row
     * @param columns  The columns of the row
     * @param required Checks that the file has the columns that a type needs
     * @return The decoder
     */
    static ParquetDecoder of(StructAccessor row, Struct columns, RequiredColumns required) {
        return new RootDecoder(row, columns, required);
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
     * @return A decoder at the same value that moves on its own
     */
    abstract ParquetDecoder copy();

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

    @Override
    public final boolean decodeNull() {
        if (isNull()) {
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
        require(Kind.FLOAT, "a float");
        float value = floatValue();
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
        } else if (leaf.bits() > 0 && leaf.bits() <= Integer.SIZE) {
            value = intValue();
        } else {
            throw mismatch("a double");
        }
        next();
        return value;
    }

    @Override
    public final BigInteger decodeBigInteger() throws IOException {
        Leaf leaf = leaf("a BigInteger");
        BigInteger value;
        if (leaf.kind() == Kind.DECIMAL) {
            BigDecimal decimal = (BigDecimal) value();
            try {
                value = decimal.toBigIntegerExact();
            } catch (ArithmeticException e) {
                throw outOfRange(decimal, "a BigInteger");
            }
        } else if (leaf.bits() > 0) {
            value = bigIntegerValue(leaf);
        } else {
            throw mismatch("a BigInteger");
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
        requireValue("an object");
        ParquetDecoder decoder = switch (column()) {
            case Struct struct -> new StructDecoder(this, structValue(), struct, type);
            case MapOf map -> {
                requireKeys(map, type);
                yield new MapDecoder(this, mapValue(), map);
            }
            default -> throw mismatch("an object");
        };
        next();
        return decoder;
    }

    /**
     * Micronaut Serialization converts the keys from text, which works for the keys that happen to fit.
     */
    private void requireKeys(MapOf map, Argument<?> type) throws SerdeException {
        Argument<?>[] arguments = type.getTypeParameters();
        if (arguments.length == 2 && map.key() instanceof Leaf key && key.bits() > KEY_BITS.getOrDefault(arguments[0].getType(), Integer.MAX_VALUE)) {
            throw new SerdeException("Cannot read keys of the type " + arguments[0].getType().getSimpleName() + " from the map in the column ["
                + path() + "], which has keys of the type " + key.description());
        }
    }

    @Override
    public final Decoder decodeArray(Argument<?> type) throws IOException {
        requireValue("an array");
        if (!(column() instanceof ListOf list)) {
            throw mismatch("an array");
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
        return decodeAny(false);
    }

    @Override
    public final JsonNode decodeNode() throws IOException {
        Object value = decodeAny(true);
        return value == null ? JsonNode.nullNode() : JsonNode.from(value);
    }

    private @Nullable Object decodeAny(boolean json) throws IOException {
        if (decodeNull()) {
            return null;
        }
        if (column() instanceof Leaf leaf) {
            if (leaf.kind() == Kind.UNSUPPORTED) {
                throw mismatch("a value");
            }
            Object value = leafValue(leaf);
            next();
            if (!json || value instanceof Number || value instanceof Boolean) {
                return value;
            }
            return value instanceof byte[] bytes ? Base64.getEncoder().encodeToString(bytes) : value.toString();
        }
        if (column() instanceof ListOf) {
            ParquetDecoder elements = (ParquetDecoder) decodeArray();
            List<@Nullable Object> list = new ArrayList<>();
            while (elements.hasNextArrayValue()) {
                list.add(elements.decodeAny(json));
            }
            return list;
        }
        ParquetDecoder values = (ParquetDecoder) decodeObject();
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        for (String key = values.decodeKey(); key != null; key = values.decodeKey()) {
            map.put(key, values.decodeAny(json));
        }
        return map;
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
        next();
        return copy;
    }

    @Override
    public final void skipValue() {
        next();
    }

    @Override
    public final void finishStructure(boolean consumeLeftElements) {
        // Nothing depends on the values that are left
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
    private static final class StructDecoder extends ParquetDecoder implements KeysAwareDecoder {
        private final ParquetDecoder parent;
        private final StructAccessor struct;
        private final Struct node;
        private final Argument<?> type;
        private final int size;
        private int index = -1;
        private boolean unknownKey;

        StructDecoder(ParquetDecoder parent, StructAccessor struct, Struct node, Argument<?> type) {
            super(parent.required);
            this.parent = parent;
            this.struct = struct;
            this.node = node;
            this.type = type;
            this.size = node.columns.length;
        }

        @Override
        public int decodeKey(Keys keys) throws IOException {
            if (!node.isBound(keys)) {
                super.required.check(type, keys, node, parent.path());
            }
            if (++index >= size) {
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
            } else {
                index++;
            }
            return index < size ? column().name() : null;
        }

        @Override
        ColumnNode column() {
            return node.columns[index];
        }

        @Override
        String path() {
            return RequiredColumns.path(parent.path(), index < 0 || index >= size ? "" : column().name());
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
        }

        @Override
        ParquetDecoder copy() {
            StructDecoder copy = new StructDecoder(parent, struct, node, type);
            copy.index = index;
            return copy;
        }
    }

    /**
     * Reads the elements of a list.
     */
    private static final class ListDecoder extends ParquetDecoder {
        private final ParquetDecoder parent;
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

        ListDecoder(ParquetDecoder parent, PqList list, ListOf node) {
            super(parent.required);
            this.parent = parent;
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
            return parent.path();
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
            return list.strings().get(index);
        }

        @Override
        byte[] binaryValue() {
            return list.binaries().get(index);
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
        ParquetDecoder copy() {
            ListDecoder copy = new ListDecoder(parent, list, node);
            copy.index = index;
            return copy;
        }
    }

    /**
     * Reads the entries of a map. Micronaut Serialization converts a key from text.
     */
    private static final class MapDecoder extends ParquetDecoder {
        private final ParquetDecoder parent;
        private final List<PqMap.Entry> entries;
        private final PqMap map;
        private final MapOf node;
        private int index = -1;

        MapDecoder(ParquetDecoder parent, PqMap map, MapOf node) {
            super(parent.required);
            this.parent = parent;
            this.map = map;
            this.entries = map.getEntries();
            this.node = node;
        }

        @Override
        public @Nullable String decodeKey() throws IOException {
            if (++index >= entries.size()) {
                return null;
            }
            PqMap.Entry entry = entry();
            if (!(node.key() instanceof Leaf key) || key.kind() == Kind.UNSUPPORTED || key.kind() == Kind.BINARY && !key.isText()) {
                throw new SerdeException("The map in the column [" + path() + "] has keys of the type " + node.key().description() + ", which cannot be read");
            }
            if (key.isText()) {
                return entry.getStringKey();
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
            return parent.path();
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
        }

        @Override
        ParquetDecoder copy() {
            MapDecoder copy = new MapDecoder(parent, map, node);
            copy.index = index;
            return copy;
        }
    }

    /**
     * Holds a single value, the record.
     */
    private static final class RootDecoder extends ParquetDecoder {
        private final StructAccessor row;
        private final Struct node;

        RootDecoder(StructAccessor row, Struct node, RequiredColumns required) {
            super(required);
            this.row = row;
            this.node = node;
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
            return row;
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
        void next() {
            // There is only one
        }

        @Override
        ParquetDecoder copy() {
            return this;
        }
    }
}
