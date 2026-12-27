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

import dev.hardwood.InputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.row.PqInterval;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareDecoder;
import io.micronaut.serde.exceptions.SerdeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the contract of {@link Decoder} promises to a deserializer of an application.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ParquetDecoderTest {

    private static final RepetitionType REQUIRED = RepetitionType.REQUIRED;
    private static final FileSchema SCHEMA = FileSchema.builder("x")
        .primitive("bool", PhysicalType.BOOLEAN, REQUIRED)
        .primitive("int", PhysicalType.INT32, REQUIRED)
        .primitive("unsigned", LogicalType.intType(32, false), REQUIRED)
        .primitive("long", PhysicalType.INT64, REQUIRED)
        .primitive("unsignedLong", LogicalType.intType(64, false), REQUIRED)
        .primitive("float", PhysicalType.FLOAT, REQUIRED)
        .primitive("double", PhysicalType.DOUBLE, REQUIRED)
        .primitive("text", LogicalType.string(), REQUIRED)
        .primitive("binary", PhysicalType.BYTE_ARRAY, REQUIRED)
        .primitive("decimal", LogicalType.decimal(5, 2), REQUIRED)
        .primitive("day", LogicalType.date(), REQUIRED)
        .primitive("null", PhysicalType.INT32, RepetitionType.OPTIONAL)
        .struct("struct", REQUIRED, struct -> struct.primitive("a", PhysicalType.INT32, REQUIRED).primitive("b", PhysicalType.INT32, REQUIRED))
        .list("list", REQUIRED, element -> element.primitive(PhysicalType.INT32, REQUIRED))
        .map("map", REQUIRED, key -> key.primitive(LogicalType.string()), value -> value.primitive(PhysicalType.INT32, REQUIRED))
        .build();
    private static final BiConsumer<StructBuilder, Integer> FILLER = (row, i) -> {
        row.setBoolean("bool", i == 1)
            .setInt("int", i)
            .setInt("unsigned", -i)
            .setLong("long", i)
            .setLong("unsignedLong", -i)
            .setFloat("float", i)
            .setDouble("double", i)
            .setString("text", "text " + i)
            .setBinary("binary", new byte[] {'a', i.byteValue()})
            .setDecimal("decimal", new BigDecimal(i + ".50"))
            .setDate("day", LocalDate.ofEpochDay(i))
            .setStruct("struct", struct -> struct.setInt("a", i).setInt("b", -i))
            .setList("list", list -> list.addInt(i).addInt(-i))
            .setMap("map", map -> {
                map.addStringKey("a").setIntValue(i);
                map.addStringKey("b").setIntValue(-i);
            });
        if (i != 1) {
            row.setInt("null", i);
        }
    };

    private ApplicationContext context;

    @BeforeAll
    void start() {
        context = ApplicationContext.run();
    }

    @AfterAll
    void stop() {
        context.close();
    }

    @Test
    void aBufferKeepsItsValueWhenTheRowMovesOn() throws IOException {
        try (ParquetFileReader reader = reader(1, 2); RowReader rows = reader.rowReader()) {
            Map<String, Decoder> buffers = new HashMap<>();
            rows.next();
            Decoder record = decoder(rows);
            Decoder object = record.decodeObject();
            for (String key = object.decodeKey(); key != null; key = object.decodeKey()) {
                buffers.put(key, object.decodeBuffer());
            }
            rows.next();

            assertTrue(buffers.get("bool").decodeBoolean());
            assertEquals(1, buffers.get("int").decodeInt());
            assertEquals(4_294_967_295L, buffers.get("unsigned").decodeLong());
            assertEquals(1, buffers.get("long").decodeLong());
            assertEquals(new BigInteger("18446744073709551615"), buffers.get("unsignedLong").decodeBigInteger());
            assertEquals(1f, buffers.get("float").decodeFloat());
            assertEquals(1d, buffers.get("double").decodeDouble());
            assertEquals("text 1", buffers.get("text").decodeString());
            assertArrayEquals(new byte[] {'a', 1}, buffers.get("binary").decodeBinary());
            assertEquals(new BigDecimal("1.50"), buffers.get("decimal").decodeBigDecimal());
            assertEquals(LocalDate.ofEpochDay(1), buffers.get("day").decodeArbitrary());
            assertTrue(buffers.get("null").decodeNull());
            assertEquals(Map.of("a", 1, "b", -1), buffers.get("struct").decodeArbitrary());
            assertEquals(List.of(1, -1), buffers.get("list").decodeArbitrary());
            assertEquals(Map.of("a", 1, "b", -1), buffers.get("map").decodeArbitrary());
        }
    }

    @Test
    void aBufferOfABufferAndOfTheRecord() throws IOException {
        try (ParquetFileReader reader = reader(1, 2); RowReader rows = reader.rowReader()) {
            rows.next();
            Decoder record = decoder(rows).decodeBuffer();
            Decoder again = record.decodeBuffer();
            Object expected = decoder(rows).decodeArbitrary();
            rows.next();

            assertEquals(comparable(expected), comparable(again.decodeArbitrary()));
        }
    }

    @Test
    void unsupportedDataFailsAtTheBufferAndNotBefore() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("value", LogicalType.interval(), REQUIRED).build();
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(
            ParquetFixture.byHand(schema, List.of(1), (row, i) -> row.setInterval("value", new PqInterval(1, 2, 3)))));
             RowReader rows = reader.rowReader()) {
            rows.next();
            Decoder object = decoder(rows, schema).decodeObject();
            object.decodeKey();
            Decoder buffer = object.decodeBuffer();

            assertFalse(buffer.decodeNull());
            assertEquals("Cannot read text from the column [value] of the type INTERVAL",
                assertThrows(SerdeException.class, buffer::decodeString).getMessage());
        }
    }

    @Test
    void aBufferNamesItsColumnWhenItsParentMovesOn() throws IOException {
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            Decoder object = decoder(rows).decodeObject();
            Decoder buffer = null;
            for (String key = object.decodeKey(); key != null; key = object.decodeKey()) {
                if (key.equals("struct")) {
                    Decoder struct = object.decodeObject();
                    struct.decodeKey();
                    buffer = struct.decodeBuffer();
                }
            }
            Decoder moved = buffer;

            assertEquals("Cannot read text from the column [struct.a] of the type INT", assertThrows(SerdeException.class, moved::decodeString).getMessage());
        }
    }

    @Test
    void finishingAStructureRequiresThatItWasRead() throws IOException {
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            for (String column : List.of("struct", "list", "map")) {
                List<Integer> values = new ArrayList<>();

                Decoder structure = open(rows, column);
                assertThrows(IllegalStateException.class, structure::finishStructure);
                next(structure);
                if (!column.equals("list")) {
                    // The key has been read but not its value
                    assertThrows(IllegalStateException.class, structure::finishStructure);
                }
                values.add(structure.decodeInt());
                assertThrows(IllegalStateException.class, () -> structure.finishStructure(false), column);
                next(structure);
                values.add(structure.decodeInt());
                structure.finishStructure();
                assertEquals(List.of(1, -1), values);

                Decoder skipped = open(rows, column);
                next(skipped);
                skipped.skipValue();
                skipped.finishStructure(true);
                assertFalse(skipped.hasNextArrayValue());
                assertTrue(column.equals("list") || skipped.decodeKey() == null);
                skipped.close();

                Decoder untouched = open(rows, column);
                untouched.finishStructure(true);
                untouched.close();
            }
        }
    }

    @Test
    void finishingAStructureThatWasReadByItsKeys() throws IOException {
        Keys keys = Keys.create("b");
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            KeysAwareDecoder struct = KeysAwareDecoder.of(open(rows, "struct"));
            assertEquals(KeysAwareDecoder.MATCH_UNKNOWN_NAME, struct.decodeKey(keys));
            assertEquals("a", struct.decodeKey());
            struct.skipValue();
            assertThrows(IllegalStateException.class, struct::finishStructure);
            assertEquals(0, struct.decodeKey(keys));
            assertEquals(-1, struct.decodeInt());
            struct.finishStructure();
            assertEquals(KeysAwareDecoder.MATCH_END_OBJECT, struct.decodeKey(keys));
            struct.finishStructure();
        }
    }

    @Test
    void keysMatchInAnyCaseIfTheyAskForIt() throws IOException {
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            KeysAwareDecoder struct = KeysAwareDecoder.of(open(rows, "struct"));

            assertEquals(0, struct.decodeKey(Keys.create(List.of("A", "B"), true)));
        }
    }

    @Test
    void aColumnThatWasNotReadButIsWantedIsNotLost() throws IOException {
        RequiredColumns required = new RequiredColumns(ParquetFixture.registry(context));
        ColumnNode.Struct columns = new ColumnNode.Struct(SCHEMA.getRootNode(), "int"::equals);
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            KeysAwareDecoder object = KeysAwareDecoder.of(ParquetDecoder.of(rows, columns, required, ParquetFixture.registry(context).documents()).decodeObject(Argument.of(Object.class)));

            SerdeException e = assertThrows(SerdeException.class, () -> object.decodeKey(Keys.create("int", "text")));
            assertEquals("The column [text] was not read from the file, because the properties of [java.lang.Object] do not show that it is needed", e.getMessage());
        }
    }

    @Test
    void decodeArbitraryEnforcesMaximumNestingDepth() throws IOException {
        RequiredColumns required = new RequiredColumns(ParquetFixture.registry(context));
        ColumnNode.Struct columns = new ColumnNode.Struct(SCHEMA.getRootNode(), column -> true);
        try (ParquetFileReader reader = reader(1); RowReader rows = reader.rowReader()) {
            rows.next();
            Decoder decoder = ParquetDecoder.of(rows, columns, required, ParquetFixture.registry(context).documents(), 1);
            assertThrows(SerdeException.class, decoder::decodeArbitrary);
        }
    }

    private static void next(Decoder structure) throws IOException {
        // A list has no keys
        if (!structure.hasNextArrayValue()) {
            structure.decodeKey();
        }
    }

    private Decoder open(RowReader rows, String column) throws IOException {
        Decoder object = decoder(rows).decodeObject();
        String key = object.decodeKey();
        while (!column.equals(key)) {
            assertNotNull(key, () -> "The column [" + column + "] was not read");
            object.skipValue();
            key = object.decodeKey();
        }
        return column.equals("list") ? object.decodeArray() : object.decodeObject();
    }

    private ParquetDecoder decoder(RowReader rows) throws SerdeException {
        return decoder(rows, SCHEMA);
    }

    private ParquetDecoder decoder(RowReader rows, FileSchema schema) throws SerdeException {
        ParquetSerdeRegistry registry = ParquetFixture.registry(context);
        return ParquetDecoder.of(rows, new ColumnNode.Struct(schema.getRootNode(), column -> true), new RequiredColumns(registry), registry.documents());
    }

    private static ParquetFileReader reader(Integer... records) throws IOException {
        return ParquetFileReader.open(InputFile.of(ParquetFixture.byHand(SCHEMA, List.of(records), FILLER)));
    }

    @SuppressWarnings("unchecked")
    private static Object comparable(Object record) {
        Map<String, Object> values = new TreeMap<>((Map<String, Object>) record);
        values.computeIfPresent("binary", (key, value) -> List.of(((byte[]) value)[0], ((byte[]) value)[1]));
        return values;
    }
}
