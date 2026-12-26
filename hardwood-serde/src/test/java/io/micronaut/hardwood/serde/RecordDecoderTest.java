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

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.hardwood.InputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.metadata.SchemaElement;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.core.type.Argument;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.naming.SnakeCaseStrategy;
import io.micronaut.serde.exceptions.SerdeException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Files whose schema is not the one that is generated for the type.
 */
@ParameterizedClass
@ValueSource(booleans = {false, true})
class RecordDecoderTest {

    private static final RepetitionType REQUIRED = RepetitionType.REQUIRED;
    private static final RepetitionType OPTIONAL = RepetitionType.OPTIONAL;
    private static final Instant INSTANT = Instant.parse("2024-02-29T12:34:56.123456Z");

    private final ApplicationContext context;

    RecordDecoderTest(boolean runtimeDeserializers) {
        context = ApplicationContext.run(Map.of(
            "micronaut.serde.deserialization.disable-generated-deserializer", runtimeDeserializers,
            // A setting for JSON that must not have an effect
            "micronaut.serde.deserialization.ignore-unknown", false
        ));
    }

    @AfterEach
    void close() {
        context.close();
    }

    @Test
    void readsOnlyTheColumnsOfTheType() throws IOException {
        FileSchema schema = FileSchema.builder("person")
            .primitive("unused", PhysicalType.INT64, REQUIRED)
            .primitive("name", LogicalType.string(), REQUIRED)
            .struct("home", OPTIONAL, home -> home
                .primitive("country", LogicalType.string(), REQUIRED)
                .primitive("city", LogicalType.string(), REQUIRED))
            .list("other", REQUIRED, element -> element.primitive(LogicalType.string(), REQUIRED))
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row
            .setLong("unused", 7)
            .setString("name", "Ada")
            .setStruct("home", home -> home.setString("country", "UK").setString("city", "London"))
            .setList("other", list -> list.addString("x"))
            .setLong("id", 1));

        assertEquals(List.of(new Person(1, "Ada", new Address("London", null))), ParquetFixture.decode(context, Person.class, file));
        assertEquals(List.of("name", "home", "id"), projection(Person.class, schema));
    }

    @Test
    void readsNoValuesIfTheFileHasNoneOfTheColumns() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("other", PhysicalType.INT64, REQUIRED).build(), row -> row.setLong("other", 1));

        assertEquals(List.of(new Named(null, 3)), ParquetFixture.decode(context, Named.class, file));
    }

    @Test
    void aMissingColumnIsRefusedBeforeTheFirstRecord() {
        FileSchema schema = FileSchema.builder("person").primitive("name", LogicalType.string(), REQUIRED).build();
        SerdeException e = assertThrows(SerdeException.class, () -> projection(Person.class, schema));

        assertEquals("The file has no column [id], which [" + Person.class.getName()
            + "] requires. Make the property nullable or give it a default value to read files without the column", e.getMessage());
    }

    @Test
    void aMissingColumnOfAGroupIsRefused() throws IOException {
        FileSchema schema = FileSchema.builder("person")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("name", LogicalType.string(), REQUIRED)
            .struct("home", REQUIRED, home -> home.primitive("zip", LogicalType.string(), REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row.setLong("id", 1).setString("name", "Ada").setStruct("home", home -> home.setString("zip", "1")));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Person.class, file));

        assertTrue(e.getMessage().startsWith("The file has no column [home.city]"), e.getMessage());
    }

    @Test
    void aMissingColumnOfAGroupIsRefusedForEveryRecord() throws IOException {
        FileSchema schema = FileSchema.builder("x").struct("value", REQUIRED, value -> value.primitive("other", PhysicalType.INT32, REQUIRED)).build();
        ByteBuffer file = ParquetFixture.byHand(schema, List.of(1, 2), (row, i) -> row.setStruct("value", value -> value.setInt("other", i)));
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file));
             RecordDecoder<Outer> decoder = new RecordDecoder<>(ParquetFixture.registry(context), schema, Argument.of(Outer.class));
             RowReader rows = reader.rowReader()) {
            for (int i = 0; i < 2; i++) {
                rows.next();
                assertThrows(SerdeException.class, () -> decoder.read(rows));
            }
        }
    }

    @Test
    void aColumnWithAnAliasIsNotMissing() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("old_name", LogicalType.string(), REQUIRED).build(), row -> row.setString("old_name", "Ada"));

        assertEquals(List.of(new Renamed("Ada")), ParquetFixture.decode(context, Renamed.class, file));
    }

    @Test
    void propertiesOfABeanKeepTheirInitialValue() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).build(), row -> row.setString("name", "Ada"));
        Bean bean = ParquetFixture.decode(context, Bean.class, file).getFirst();

        assertEquals("Ada", bean.getName());
        assertEquals(5, bean.getCount());
    }

    @Test
    void namesOfAStrategy() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("first_name", LogicalType.string(), REQUIRED).build();

        assertEquals(List.of(new Snake("Ada")), ParquetFixture.decode(context, Snake.class, file(schema, row -> row.setString("first_name", "Ada"))));
        SerdeException e = assertThrows(SerdeException.class, () ->
            projection(Snake.class, FileSchema.builder("x").primitive("firstName", LogicalType.string(), REQUIRED).build()));
        assertTrue(e.getMessage().startsWith("The file has no column [first_name]"), e.getMessage());
    }

    @Test
    void readsEveryColumnForATypeThatTakesAnyName() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("a", PhysicalType.INT32, REQUIRED)
            .primitive("b", LogicalType.string(), REQUIRED)
            .build();
        Open open = ParquetFixture.decode(context, Open.class, file(schema, row -> row.setLong("id", 1).setInt("a", 2).setString("b", "c"))).getFirst();

        assertEquals(1, open.id);
        assertEquals(Map.of("a", 2, "b", "c"), open.values);
    }

    @Test
    void readsEveryColumnForAnUntypedRecord() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("unsigned", LogicalType.intType(32, false), REQUIRED)
            .primitive("missing", PhysicalType.INT64, OPTIONAL)
            .primitive("day", LogicalType.date(), REQUIRED)
            .struct("home", REQUIRED, home -> home.primitive("city", LogicalType.string(), REQUIRED))
            .list("numbers", REQUIRED, element -> element.primitive(PhysicalType.DOUBLE, OPTIONAL))
            .map("ages", REQUIRED, key -> key.primitive(LogicalType.string()), value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row
            .setLong("id", 1)
            .setInt("unsigned", -1)
            .setDate("day", LocalDate.EPOCH)
            .setStruct("home", home -> home.setString("city", "Rome"))
            .setList("numbers", list -> list.addDouble(1.5).addNull())
            .setMap("ages", map -> map.addStringKey("a").setIntValue(3)));

        Map<String, Object> record = ParquetFixture.decode(context, Argument.mapOf(String.class, Object.class), InputFile.of(file)).getFirst();
        assertEquals("{id=1, unsigned=4294967295, missing=null, day=1970-01-01, home={city=Rome}, numbers=[1.5, null], ages={a=3}}", record.toString());
        assertEquals(LocalDate.EPOCH, record.get("day"));

        JsonNode node = ParquetFixture.decode(context, Argument.of(JsonNode.class), InputFile.of(file)).getFirst();
        assertEquals("1970-01-01", node.get("day").getStringValue());
        assertEquals(4294967295L, node.get("unsigned").getLongValue());
        assertEquals("Rome", node.get("home").get("city").getStringValue());
    }

    @Test
    void aStructAsAMapAndAMapAsAnObject() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .struct("ages", REQUIRED, ages -> ages.primitive("a", PhysicalType.INT32, REQUIRED).primitive("b", PhysicalType.INT32, REQUIRED))
            .map("home", REQUIRED, key -> key.primitive(LogicalType.string()), value -> value.primitive(LogicalType.string(), REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row
            .setStruct("ages", ages -> ages.setInt("a", 1).setInt("b", 2))
            .setMap("home", map -> {
                map.addStringKey("other").setStringValue("x");
                map.addStringKey("city").setStringValue("Rome");
            }));

        assertEquals(List.of(new Swapped(Map.of("a", 1, "b", 2), new Address("Rome", null))), ParquetFixture.decode(context, Swapped.class, file));
    }

    @Test
    void numbersAreReadAsAnyTypeThatHoldsThem() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("aShort", LogicalType.intType(8, true), REQUIRED)
            .primitive("anInt", LogicalType.intType(16, false), REQUIRED)
            .primitive("aLong", PhysicalType.INT32, REQUIRED)
            .primitive("unsigned", LogicalType.intType(32, false), REQUIRED)
            .primitive("aDouble", PhysicalType.FLOAT, REQUIRED)
            .primitive("intAsDouble", PhysicalType.INT32, REQUIRED)
            .primitive("decimal", PhysicalType.INT64, REQUIRED)
            .primitive("integer", LogicalType.intType(64, false), REQUIRED)
            .primitive("scaled", LogicalType.decimal(10, 2), REQUIRED)
            .primitive("number", PhysicalType.DOUBLE, REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row
            .setInt("aShort", -5)
            .setInt("anInt", 65_535)
            .setInt("aLong", -7)
            .setInt("unsigned", -1)
            .setFloat("aDouble", 1.5f)
            .setInt("intAsDouble", 3)
            .setLong("decimal", 12)
            .setLong("integer", -1)
            .setDecimal("scaled", new BigDecimal("5.00"))
            .setDouble("number", 2.5));

        assertEquals(
            List.of(new Numbers((short) -5, 65_535, -7L, 4_294_967_295L, 1.5, 3, BigDecimal.valueOf(12), new BigInteger("18446744073709551615"), BigInteger.valueOf(5), 2.5)),
            ParquetFixture.decode(context, Numbers.class, file));
    }

    @Test
    void numbersAreNotReadAsASmallerType() {
        assertRefused("Cannot read an int from the column [value] of the type LONG", AnInt.class, PhysicalType.INT64, null, row -> row.setLong("value", 1));
        assertRefused("Cannot read an int from the column [value] of the type INT(32, unsigned)", AnInt.class, null, LogicalType.intType(32, false), row -> row.setInt("value", 1));
        assertRefused("Cannot read a byte from the column [value] of the type INT", AByte.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
        assertRefused("Cannot read a byte from the column [value] of the type INT(8, unsigned)", AByte.class, null, LogicalType.intType(8, false), row -> row.setInt("value", 1));
        assertRefused("Cannot read a float from the column [value] of the type DOUBLE", AFloat.class, PhysicalType.DOUBLE, null, row -> row.setDouble("value", 1));
        assertRefused("Cannot read a double from the column [value] of the type LONG", ADouble.class, PhysicalType.INT64, null, row -> row.setLong("value", 1));
        assertRefused("Cannot read the value 1.50 of a column of the type DECIMAL as a BigInteger", Integral.class, null, LogicalType.decimal(5, 2),
            row -> row.setDecimal("value", new BigDecimal("1.5")));
    }

    @Test
    void valuesOfAnotherTypeAreRefused() {
        assertRefused("Cannot read an int from the column [value] of the type TEXT", AnInt.class, null, LogicalType.string(), row -> row.setString("value", "1"));
        assertRefused("Cannot read text from the column [value] of the type INT", Text.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
        assertRefused("Cannot read an instant from the column [value] of the type LOCAL_DATE_TIME", Time.class, null,
            LogicalType.timestamp(false, LogicalType.TimeUnit.MICROS), row -> row.setLocalTimestamp("value", LocalDateTime.of(2024, 1, 1, 0, 0)));
        assertRefused("Cannot read an array from the column [value] of the type INT", Numerals.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
        assertRefused("Cannot read an object from the column [value] of the type INT", Homes.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
    }

    @Test
    void keysAreNotReadAsASmallerType() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .map("ages", REQUIRED, key -> key.primitive(PhysicalType.INT64), value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row.setMap("ages", map -> map.addLongKey(1).setIntValue(2)));

        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, IntKeys.class, file));
        assertEquals("Cannot read keys of the type Integer from the map in the column [ages], which has keys of the type LONG", e.getMessage());
        assertEquals(List.of(new LongKeys(Map.of(1L, 2))), ParquetFixture.decode(context, LongKeys.class, file));
    }

    @Test
    void aRepeatedFieldIsAList() {
        // Hardwood does not write these files
        FileSchema schema = FileSchema.fromSchemaElements(List.of(
            new SchemaElement("x", null, null, null, 1, null, null, null, null, null),
            new SchemaElement("values", PhysicalType.INT32, null, RepetitionType.REPEATED, null, null, null, null, null, null)
        ));
        ColumnNode.Struct columns = (ColumnNode.Struct) ColumnNode.of(schema.getRootNode());

        assertEquals("INT", assertInstanceOf(ColumnNode.ListOf.class, columns.columns[0]).element().description());
    }

    @Test
    void aNullForAPrimitive() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("value", PhysicalType.INT32, OPTIONAL).build(), row -> { });
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, AnInt.class, file));

        assertTrue(e.getMessage().contains("value"), e.getMessage());
    }

    @Test
    void valuesThatAreStoredAsText() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("id", LogicalType.string(), REQUIRED)
            .primitive("created", LogicalType.string(), REQUIRED)
            .primitive("day", LogicalType.string(), REQUIRED)
            .primitive("plain", PhysicalType.BYTE_ARRAY, REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row
            .setString("id", new UUID(1, 2).toString())
            .setString("created", INSTANT.toString())
            .setString("day", "29.02.2024")
            .setBinary("plain", "text".getBytes()));

        assertEquals(List.of(new Texts(new UUID(1, 2), INSTANT, LocalDate.of(2024, 2, 29), "text")), ParquetFixture.decode(context, Texts.class, file));
    }

    @Test
    void theDeserializerOfTheApplicationApplies() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("value", LogicalType.date(), REQUIRED).primitive("other", PhysicalType.INT32, REQUIRED).build();
        ByteBuffer file = file(schema, row -> row.setDate("value", LocalDate.EPOCH).setInt("other", 1));

        assertEquals(List.of(new Day(LocalDate.EPOCH)), ParquetFixture.decode(context, Day.class, file));
        try (ApplicationContext custom = ApplicationContext.run(Map.of("test.day-deserializer", true))) {
            assertEquals(List.of(new Day(LocalDate.MAX)), ParquetFixture.decode(custom, Day.class, file));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void binaryDataIsACopy(int size) throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("value", PhysicalType.BYTE_ARRAY, REQUIRED).build(), row -> row.setBinary("value", new byte[size]));

        assertArrayEquals(new byte[size], ParquetFixture.decode(context, Data.class, file).getFirst().value());
    }

    @Test
    void optionalPropertiesCanBeMissing() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("other", PhysicalType.INT32, REQUIRED).build(), row -> row.setInt("other", 1));
        Optionals optionals = ParquetFixture.decode(context, Optionals.class, file).getFirst();

        assertEquals(Optional.empty(), optionals.text());
        assertNull(optionals.number());
    }

    private <T> void assertRefused(String message, Class<T> type, @Nullable PhysicalType physicalType, @Nullable LogicalType logicalType, Consumer<StructBuilder> filler) {
        FileSchema.Builder schema = FileSchema.builder("x");
        FileSchema file = (logicalType == null ? schema.primitive("value", physicalType, REQUIRED) : schema.primitive("value", logicalType, REQUIRED)).build();
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, type, file(file, filler)));

        assertEquals(message, e.getMessage());
    }

    private List<String> projection(Class<?> type, FileSchema schema) throws IOException {
        try (RecordDecoder<?> decoder = new RecordDecoder<>(ParquetFixture.registry(context), schema, Argument.of(type))) {
            return decoder.projection().getProjectedColumnNames();
        }
    }

    private static ByteBuffer file(FileSchema schema, Consumer<StructBuilder> filler) throws IOException {
        return ParquetFixture.byHand(schema, List.of(1), (row, value) -> filler.accept(row));
    }

    @Serdeable
    record Person(long id, String name, @Nullable Address home) {
    }

    @Serdeable
    record Address(String city, @Nullable String zip) {
    }

    @Serdeable
    record Named(@Nullable String name, @Bindable(defaultValue = "3") int count) {
    }

    @Serdeable
    record Renamed(@JsonProperty("name") @JsonAlias("old_name") String name) {
    }

    @Serdeable(naming = SnakeCaseStrategy.class)
    record Snake(String firstName) {
    }

    @Serdeable
    record Swapped(Map<String, Integer> ages, Address home) {
    }

    @Serdeable
    record Numbers(short aShort, int anInt, long aLong, long unsigned, double aDouble, double intAsDouble, BigDecimal decimal, BigInteger integer,
                   BigInteger scaled, Number number) {
    }

    @Serdeable
    record AnInt(int value) {
    }

    @Serdeable
    record Outer(AnInt value) {
    }

    @Serdeable
    record IntKeys(Map<Integer, Integer> ages) {
    }

    @Serdeable
    record LongKeys(Map<Long, Integer> ages) {
    }

    @Serdeable
    record AByte(byte value) {
    }

    @Serdeable
    record AFloat(float value) {
    }

    @Serdeable
    record ADouble(double value) {
    }

    @Serdeable
    record Integral(BigInteger value) {
    }

    @Serdeable
    record Text(String value) {
    }

    @Serdeable
    record Time(Instant value) {
    }

    @Serdeable
    record Numerals(List<Integer> value) {
    }

    @Serdeable
    record Homes(Address value) {
    }

    @Serdeable
    record Data(byte[] value) {
    }

    @Serdeable
    record Day(LocalDate value) {
    }

    @Serdeable
    record Optionals(Optional<String> text, @Nullable Integer number) {
    }

    @Serdeable
    record Texts(UUID id, Instant created, @JsonFormat(pattern = "dd.MM.yyyy") LocalDate day, String plain) {
    }

    @Serdeable
    static class Bean {
        private String name = "";
        private int count = 5;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    @Serdeable
    static class Open {
        long id;
        final Map<String, Object> values = new HashMap<>();

        public void setId(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }

        @JsonAnySetter
        public void set(String name, Object value) {
            values.put(name, value);
        }
    }

    @Singleton
    @Requires(property = "test.day-deserializer")
    static class DayDeserializer implements Deserializer<LocalDate> {
        @Override
        public LocalDate deserialize(Decoder decoder, DecoderContext context, Argument<? super LocalDate> type) throws IOException {
            decoder.skipValue();
            return LocalDate.MAX;
        }
    }
}
