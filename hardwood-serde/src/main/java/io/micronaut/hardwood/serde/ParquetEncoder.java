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
import dev.hardwood.row.PqFile;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ListBuilder;
import dev.hardwood.writer.MapBuilder;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.serde.ColumnNode.Kind;
import io.micronaut.hardwood.serde.ColumnNode.Leaf;
import io.micronaut.hardwood.serde.ColumnNode.ListOf;
import io.micronaut.hardwood.serde.ColumnNode.MapOf;
import io.micronaut.hardwood.serde.ColumnNode.Struct;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Encodes records into the rows of a Parquet file.
 *
 * <p>Hardwood opens a nested struct, list or map only for the duration of a lambda, while an encoder opens
 * it in one call and closes it in a later one. Values at the top level of a record therefore go straight to
 * the row, and nested values onto a tape that is replayed inside Hardwood's lambdas when the outermost
 * nested structure ends. The tape and the lambdas are reused for every record.</p>
 *
 * <p>An encoder belongs to one writer and is not thread safe.</p>
 */
@Internal
final class ParquetEncoder implements KeysAwareEncoder {

    private static final int INITIAL_TAPE_SIZE = 64;
    private static final int MAX_RETAINED_TAPE_SIZE = 4096;
    private static final int MAX_TAPE_SIZE = Integer.MAX_VALUE - 8;
    private static final int NOT_IN_RECORD = -1;
    private static final int NO_COLUMN = -1;
    private static final int NO_MAP_VALUE = -1;

    private final Struct root;
    private final Documents documents;

    // The structures that are open, from the record inwards, the column each struct is at and whether that has no value yet
    private final ColumnNode[] scopes;
    private final int[] columns;
    private final boolean[] missing;
    private int depth = NOT_IN_RECORD;
    private boolean recordOpened;

    private Op[] ops = new Op[INITIAL_TAPE_SIZE];
    private int[] opColumns = new int[INITIAL_TAPE_SIZE];
    private long[] numbers = new long[INITIAL_TAPE_SIZE];
    private @Nullable Object[] objects = new Object[INITIAL_TAPE_SIZE];
    private int size;
    private int position;
    // Where on the tape the value of the last map key belongs
    private int mapValue = NO_MAP_VALUE;

    private final Consumer<StructBuilder> structReplay = this::replayStruct;
    private final Consumer<ListBuilder> listReplay = this::replayList;
    private final Consumer<MapBuilder> mapReplay = this::replayMap;

    private @Nullable StructBuilder row;
    private @Nullable RuntimeException rejection;

    ParquetEncoder(FileSchema schema, Documents documents) throws SerdeException {
        this(schema, documents, ColumnNode.DEFAULT_MAX_DEPTH);
    }

    ParquetEncoder(FileSchema schema, Documents documents, int maxDepth) throws SerdeException {
        this.documents = documents;
        root = (Struct) ColumnNode.of(schema.getRootNode(), maxDepth);
        int treeDepth = root.depth();
        scopes = new ColumnNode[treeDepth];
        columns = new int[treeDepth];
        missing = new boolean[treeDepth];
    }

    /**
     * Start a record.
     *
     * @param row The row to write it to
     */
    void startRecord(StructBuilder row) {
        this.row = row;
        rejection = null;
        depth = NOT_IN_RECORD;
        recordOpened = false;
        clearTape();
    }

    /**
     * End a record. Hardwood would write null for whatever a serializer has left out or not finished.
     *
     * @throws SerdeException if the record is not one whole object
     */
    void finishRecord() throws SerdeException {
        if (depth != NOT_IN_RECORD) {
            String column = path(depth - 1);
            throw new SerdeException("A serializer did not finish the " + (column.isEmpty() ? "record" : "column [" + column + "]"));
        }
        if (!recordOpened) {
            throw new SerdeException("A serializer did not write the record");
        }
    }

    /**
     * What Hardwood threw for a value of the current record. Serializers wrap the exceptions of an encoder,
     * but Hardwood has to see its own to tell a record that it rejects from any other failure.
     *
     * @return The exception, or null if there was none
     */
    @Nullable RuntimeException rejection() {
        return rejection;
    }

    @Override
    public Encoder encodeObject(Argument<?> type) throws IOException {
        if (depth == NOT_IN_RECORD) {
            if (recordOpened) {
                throw new SerdeException("A serializer wrote a second object for a record");
            }
            recordOpened = true;
            depth = 0;
            scopes[0] = root;
            columns[0] = NO_COLUMN;
            missing[0] = false;
            return this;
        }
        ColumnNode column = column();
        if (column instanceof Struct) {
            return open(Op.STRUCT, column);
        }
        if (column instanceof MapOf) {
            return open(Op.MAP, column);
        }
        if (isDocument(column)) {
            return DocumentEncoder.object(this, documents.encoder(), type);
        }
        throw mismatch(column, "an object");
    }

    @Override
    public Encoder encodeArray(Argument<?> type) throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write [" + type.getTypeName() + "] as a record of a Parquet file, because it is written as an array");
        }
        ColumnNode column = column();
        if (column instanceof ListOf) {
            return open(Op.LIST, column);
        }
        if (isDocument(column)) {
            return DocumentEncoder.array(this, documents.encoder(), type);
        }
        throw mismatch(column, "an array");
    }

    private static boolean isDocument(ColumnNode column) {
        return column instanceof Leaf leaf && leaf.kind() == Kind.JSON;
    }

    /**
     * @return Whether the next value is stored as a JSON document
     * @throws SerdeException if there is no column for a value
     */
    boolean isAtDocument() throws SerdeException {
        return depth != NOT_IN_RECORD && isDocument(column());
    }

    void encodeDocument(JsonNode value) throws IOException {
        encodeString(documents.write(value, currentPath()));
    }

    private Encoder open(Op op, ColumnNode structure) {
        append(op, 0, null);
        scopes[++depth] = structure;
        columns[depth] = NO_COLUMN;
        missing[depth] = false;
        return this;
    }

    @Override
    public void finishStructure() throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("No structure is open to finish");
        }
        if (scopes[depth] instanceof MapOf && mapValue == size) {
            throw incompleteEntry("a key without a value");
        }
        requireValue();
        if (depth-- == 0) {
            return;
        }
        append(Op.END, 0, null);
        if (depth == 0) {
            try {
                setColumn();
            } finally {
                clearTape();
            }
        }
    }

    @Override
    public void encodeKey(Keys keys, int index) throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write a key outside a record");
        }
        if (scopes[depth] instanceof Struct struct) {
            int column = struct.indexOf(keys, index);
            if (column < 0) {
                throw unknownColumn(Struct.names(keys)[index]);
            }
            startColumn(column);
        } else {
            encodeKey(Struct.names(keys)[index]);
        }
    }

    @Override
    public void encodeKey(String key) throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write a key outside a record");
        }
        switch (scopes[depth]) {
            case Struct struct -> {
                int column = struct.indexOf(key);
                if (column < 0) {
                    throw unknownColumn(key);
                }
                startColumn(column);
            }
            case MapOf map -> encodeMapKey(map, key);
            default -> throw new SerdeException("Column [" + currentPath() + "] is a list and has no key [" + key + "]");
        }
    }

    private void startColumn(int column) throws SerdeException {
        requireValue();
        columns[depth] = column;
        missing[depth] = true;
    }

    /**
     * Hardwood would write null for a column that has got a key and no value.
     */
    private void requireValue() throws SerdeException {
        if (missing[depth]) {
            throw new SerdeException("A serializer did not write a value for the column [" + currentPath() + "]");
        }
    }

    /**
     * Micronaut Serialization turns every map key into text, so a key of another type is parsed.
     */
    private void encodeMapKey(MapOf map, String key) throws IOException {
        if (mapValue == size) {
            throw incompleteEntry("a key without a value");
        }
        Kind kind = map.key() instanceof Leaf leaf ? leaf.kind() : Kind.UNSUPPORTED;
        try {
            switch (kind) {
                case TEXT, JSON -> append(Op.TEXT, 0, key);
                case INT -> append(Op.INT, Integer.parseInt(key), null);
                case LONG -> append(Op.LONG, Long.parseLong(key), null);
                case DATE -> append(Op.DATE, 0, LocalDate.parse(key));
                case UUID -> append(Op.UUID, 0, UUID.fromString(key));
                default -> throw new SerdeException("Column [" + currentPath() + "] is a map with keys of the type "
                    + map.key().description() + ", which cannot be written");
            }
            mapValue = size;
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new SerdeException("The key [" + key + "] of the map in column [" + currentPath() + "] is not of the type " + kind, e);
        }
    }

    @Override
    public void encodeString(String value) throws IOException {
        Leaf leaf = leaf("text");
        // Text in a JSON column is the document itself
        if (leaf.kind() != Kind.TEXT && leaf.kind() != Kind.JSON) {
            throw mismatch(leaf, "text");
        }
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setString(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.TEXT, 0, value);
    }

    @Override
    public void encodeBoolean(boolean value) throws IOException {
        require(Kind.BOOLEAN, "a boolean");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setBoolean(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.BOOLEAN, value ? 1 : 0, null);
    }

    @Override
    public void encodeByte(byte value) throws IOException {
        encodeInt(value);
    }

    @Override
    public void encodeShort(short value) throws IOException {
        encodeInt(value);
    }

    @Override
    public void encodeChar(char value) throws IOException {
        encodeString(String.valueOf(value));
    }

    @Override
    public void encodeInt(int value) throws IOException {
        switch (leaf("an int").kind()) {
            case INT -> {
                if (depth == 0) {
                    StructBuilder target = record();
                    int col = columns[0];
                    try {
                        target.setInt(col, value);
                    } catch (RuntimeException e) {
                        rejection = e;
                        throw e;
                    }
                    return;
                }
                append(Op.INT, value, null);
            }
            case LONG -> {
                if (depth == 0) {
                    StructBuilder target = record();
                    int col = columns[0];
                    try {
                        target.setLong(col, value);
                    } catch (RuntimeException e) {
                        rejection = e;
                        throw e;
                    }
                    return;
                }
                append(Op.LONG, value, null);
            }
            default -> throw mismatch(column(), "an int");
        }
    }

    @Override
    public void encodeLong(long value) throws IOException {
        require(Kind.LONG, "a long");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setLong(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.LONG, value, null);
    }

    @Override
    public void encodeFloat(float value) throws IOException {
        Leaf leaf = require(Kind.FLOAT, "a float");
        float adjusted = leaf.type() == PhysicalType.FLOAT ? value : roundToHalf(value);
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setFloat(col, adjusted);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.FLOAT, Float.floatToRawIntBits(adjusted), null);
    }

    /**
     * Hardwood refuses a value that half precision cannot hold exactly, unless the writer is configured to
     * round, which would also round decimals. One that is too large is left for it to refuse.
     */
    private static float roundToHalf(float value) {
        float half = Float.float16ToFloat(Float.floatToFloat16(value));
        return Float.isInfinite(half) ? value : half;
    }

    @Override
    public void encodeDouble(double value) throws IOException {
        require(Kind.DOUBLE, "a double");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setDouble(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.DOUBLE, Double.doubleToRawLongBits(value), null);
    }

    @Override
    public void encodeBigInteger(BigInteger value) throws IOException {
        encodeBigDecimal(new BigDecimal(value));
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) throws IOException {
        require(Kind.DECIMAL, "a decimal");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setDecimal(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.DECIMAL, 0, value);
    }

    @Override
    public void encodeBinary(byte[] value) throws IOException {
        require(Kind.BINARY, "binary data");
        // Hardwood keeps the array until it writes the row group, long after the record is written
        byte[] copy = value.clone();
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setBinary(col, copy);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.BINARY, 0, copy);
    }

    @Override
    public void encodeNull() throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write null as a record of a Parquet file");
        }
        // Any column can be null, but there has to be one. Serializers also write the key of a map entry as null
        column();
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setNull(col);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.NULL, 0, null);
    }

    void encodeDate(LocalDate value) throws IOException {
        require(Kind.DATE, "a date");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setDate(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.DATE, 0, value);
    }

    void encodeTime(LocalTime value) throws IOException {
        ChronoUnit unit = unit(require(Kind.TIME, "a time"));
        LocalTime adjusted = isExact(value.getNano(), unit) ? value : value.truncatedTo(unit);
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setTime(col, adjusted);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.TIME, 0, adjusted);
    }

    void encodeInstant(Instant value) throws IOException {
        ChronoUnit unit = unit(require(Kind.INSTANT, "an instant"));
        Instant adjusted = isExact(value.getNano(), unit) ? value : value.truncatedTo(unit);
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setTimestamp(col, adjusted);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.INSTANT, 0, adjusted);
    }

    void encodeLocalDateTime(LocalDateTime value) throws IOException {
        ChronoUnit unit = unit(require(Kind.LOCAL_DATE_TIME, "a local date and time"));
        LocalDateTime adjusted = isExact(value.getNano(), unit) ? value : value.truncatedTo(unit);
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setLocalTimestamp(col, adjusted);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.LOCAL_DATE_TIME, 0, adjusted);
    }

    void encodeFile(PqFile value) throws IOException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write a file reference as a record of a Parquet file. A record has to be an object");
        }
        ColumnNode column = column();
        if (!(column instanceof Struct struct) || !struct.file) {
            throw mismatch(column, "a file reference");
        }
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setFile(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.FILE, 0, value);
    }

    void encodeUuid(UUID value) throws IOException {
        require(Kind.UUID, "a UUID");
        if (depth == 0) {
            StructBuilder target = record();
            int col = columns[0];
            try {
                target.setUuid(col, value);
            } catch (RuntimeException e) {
                rejection = e;
                throw e;
            }
            return;
        }
        append(Op.UUID, 0, value);
    }

    @Override
    public String currentPath() {
        return path(depth);
    }

    /**
     * The path of the column that the structures down to a depth are at.
     */
    private String path(int end) {
        StringBuilder path = new StringBuilder();
        for (int i = 0; i <= end; i++) {
            if (scopes[i] instanceof Struct struct && columns[i] >= 0) {
                path.append(path.isEmpty() ? "" : ".").append(struct.columns[columns[i]].name());
            }
        }
        return path.toString();
    }

    private static ChronoUnit unit(Leaf leaf) {
        return switch (leaf.unit()) {
            case LogicalType.TimeUnit.MILLIS -> ChronoUnit.MILLIS;
            case LogicalType.TimeUnit.NANOS -> ChronoUnit.NANOS;
            case null, default -> ChronoUnit.MICROS;
        };
    }

    private static boolean isExact(int nanos, ChronoUnit unit) {
        return switch (unit) {
            case MILLIS -> nanos % 1_000_000 == 0;
            case MICROS -> nanos % 1_000 == 0;
            default -> true;
        };
    }

    private Leaf require(Kind kind, String value) throws SerdeException {
        Leaf leaf = leaf(value);
        if (leaf.kind() != kind) {
            throw mismatch(leaf, value);
        }
        return leaf;
    }

    private Leaf leaf(String value) throws SerdeException {
        if (depth == NOT_IN_RECORD) {
            throw new SerdeException("Cannot write " + value + " as a record of a Parquet file. A record has to be an object");
        }
        if (column() instanceof Leaf leaf) {
            return leaf;
        }
        throw mismatch(column(), value);
    }

    private void requireMapKey() throws SerdeException {
        if (scopes[depth] instanceof MapOf && mapValue != size) {
            throw incompleteEntry("an entry without a key, which Parquet requires");
        }
    }

    private SerdeException incompleteEntry(String problem) {
        return new SerdeException("The map in the column [" + currentPath() + "] has " + problem);
    }

    /**
     * The column that the next value is for. It has got its value from here on.
     */
    private ColumnNode column() throws SerdeException {
        requireMapKey();
        return switch (scopes[depth]) {
            case Struct struct -> {
                int col = columns[depth];
                if (col < 0) {
                    throw new SerdeException("No column key was written before the value");
                }
                missing[depth] = false;
                yield struct.columns[col];
            }
            case ListOf list -> list.element();
            case MapOf map -> map.value();
            case Leaf leaf -> throw new IllegalStateException("The column [" + leaf.name() + "] is not a structure");
        };
    }

    private SerdeException mismatch(ColumnNode column, String value) {
        return new SerdeException("Cannot write " + value + " to the column [" + currentPath() + "] of the type " + column.description());
    }

    private SerdeException unknownColumn(String key) {
        String parent = path(depth - 1);
        return new SerdeException("The Parquet schema [" + root.name() + "] has no column [" + (parent.isEmpty() ? key : parent + "." + key) + "]");
    }

    private StructBuilder record() {
        StructBuilder record = row;
        if (record == null) {
            throw new IllegalStateException("No record was started");
        }
        return record;
    }

    private static IllegalStateException unbalanced() {
        return new IllegalStateException("Unbalanced structures");
    }

    /**
     * Sets the column of the record that the tape holds the value of.
     */
    private void setColumn() {
        position = 0;
        StructBuilder target = record();
        try {
            set(target);
        } catch (RuntimeException e) {
            rejection = e;
            throw e;
        }
    }

    private void clearTape() {
        if (size > 0) {
            Arrays.fill(objects, 0, size, null);
            size = 0;
        }
        mapValue = NO_MAP_VALUE;
        if (ops.length > MAX_RETAINED_TAPE_SIZE) {
            ops = new Op[INITIAL_TAPE_SIZE];
            opColumns = new int[INITIAL_TAPE_SIZE];
            numbers = new long[INITIAL_TAPE_SIZE];
            objects = new Object[INITIAL_TAPE_SIZE];
        }
    }

    private void append(Op op, long number, @Nullable Object object) {
        if (size == ops.length) {
            if (size == MAX_TAPE_SIZE) {
                throw new IllegalStateException("Nested record exceeds maximum encoder tape size");
            }
            int capacity = size > MAX_TAPE_SIZE / 2 ? MAX_TAPE_SIZE : size * 2;
            ops = Arrays.copyOf(ops, capacity);
            opColumns = Arrays.copyOf(opColumns, capacity);
            numbers = Arrays.copyOf(numbers, capacity);
            objects = Arrays.copyOf(objects, capacity);
        }
        ops[size] = op;
        opColumns[size] = columns[depth];
        numbers[size] = number;
        objects[size++] = object;
    }

    private void replayStruct(StructBuilder struct) {
        while (ops[position] != Op.END) {
            set(struct);
        }
        position++;
    }

    private void set(StructBuilder struct) {
        int at = position++;
        int column = opColumns[at];
        long number = numbers[at];
        Object object = objects[at];
        switch (ops[at]) {
            case STRUCT -> struct.setStruct(column, structReplay);
            case LIST -> struct.setList(column, listReplay);
            case MAP -> struct.setMap(column, mapReplay);
            case NULL -> struct.setNull(column);
            case BOOLEAN -> struct.setBoolean(column, number != 0);
            case INT -> struct.setInt(column, (int) number);
            case LONG -> struct.setLong(column, number);
            case FLOAT -> struct.setFloat(column, Float.intBitsToFloat((int) number));
            case DOUBLE -> struct.setDouble(column, Double.longBitsToDouble(number));
            case TEXT -> struct.setString(column, (String) object);
            case BINARY -> struct.setBinary(column, (byte[]) object);
            case DATE -> struct.setDate(column, (LocalDate) object);
            case TIME -> struct.setTime(column, (LocalTime) object);
            case INSTANT -> struct.setTimestamp(column, (Instant) object);
            case LOCAL_DATE_TIME -> struct.setLocalTimestamp(column, (LocalDateTime) object);
            case DECIMAL -> struct.setDecimal(column, (BigDecimal) object);
            case UUID -> struct.setUuid(column, (UUID) object);
            case FILE -> struct.setFile(column, (PqFile) object);
            default -> throw unbalanced();
        }
    }

    private void replayList(ListBuilder list) {
        while (ops[position] != Op.END) {
            int at = position++;
            long number = numbers[at];
            Object object = objects[at];
            switch (ops[at]) {
                case STRUCT -> list.addStruct(structReplay);
                case LIST -> list.addList(listReplay);
                case MAP -> list.addMap(mapReplay);
                case NULL -> list.addNull();
                case BOOLEAN -> list.addBoolean(number != 0);
                case INT -> list.addInt((int) number);
                case LONG -> list.addLong(number);
                case FLOAT -> list.addFloat(Float.intBitsToFloat((int) number));
                case DOUBLE -> list.addDouble(Double.longBitsToDouble(number));
                case TEXT -> list.addString((String) object);
                case BINARY -> list.addBinary((byte[]) object);
                case DATE -> list.addDate((LocalDate) object);
                case TIME -> list.addTime((LocalTime) object);
                case INSTANT -> list.addTimestamp((Instant) object);
                case LOCAL_DATE_TIME -> list.addLocalTimestamp((LocalDateTime) object);
                case DECIMAL -> list.addDecimal((BigDecimal) object);
                case UUID -> list.addUuid((UUID) object);
                case FILE -> list.addFile((PqFile) object);
                default -> throw unbalanced();
            }
        }
        position++;
    }

    private void replayMap(MapBuilder map) {
        while (ops[position] != Op.END) {
            int key = position++;
            MapBuilder.ValueStage entry = switch (ops[key]) {
                case TEXT -> map.addStringKey((String) objects[key]);
                case INT -> map.addIntKey((int) numbers[key]);
                case LONG -> map.addLongKey(numbers[key]);
                case DATE -> map.addDateKey((LocalDate) objects[key]);
                case UUID -> map.addUuidKey((UUID) objects[key]);
                default -> throw new IllegalStateException("Not a map key: " + ops[key]);
            };
            int at = position++;
            long number = numbers[at];
            Object object = objects[at];
            switch (ops[at]) {
                case STRUCT -> entry.setStructValue(structReplay);
                case LIST -> entry.setListValue(listReplay);
                case MAP -> entry.setMapValue(mapReplay);
                case NULL -> entry.setNullValue();
                case BOOLEAN -> entry.setBooleanValue(number != 0);
                case INT -> entry.setIntValue((int) number);
                case LONG -> entry.setLongValue(number);
                case FLOAT -> entry.setFloatValue(Float.intBitsToFloat((int) number));
                case DOUBLE -> entry.setDoubleValue(Double.longBitsToDouble(number));
                case TEXT -> entry.setStringValue((String) object);
                case BINARY -> entry.setBinaryValue((byte[]) object);
                case DATE -> entry.setDateValue((LocalDate) object);
                case TIME -> entry.setTimeValue((LocalTime) object);
                case INSTANT -> entry.setTimestampValue((Instant) object);
                case LOCAL_DATE_TIME -> entry.setLocalTimestampValue((LocalDateTime) object);
                case DECIMAL -> entry.setDecimalValue((BigDecimal) object);
                case UUID -> entry.setUuidValue((UUID) object);
                case FILE -> entry.setFileValue((PqFile) object);
                default -> throw unbalanced();
            }
        }
        position++;
    }

    /**
     * What is on the tape: a value, or the start or end of a structure.
     */
    private enum Op {
        STRUCT, LIST, MAP, END, NULL, BOOLEAN, INT, LONG, FLOAT, DOUBLE, TEXT, BINARY, DATE, TIME, INSTANT, LOCAL_DATE_TIME, DECIMAL, UUID, FILE
    }
}
