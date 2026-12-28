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
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIdentityInfo;
import com.fasterxml.jackson.annotation.JsonIdentityReference;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreType;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.ObjectIdGenerators;
import dev.hardwood.InputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.schema.SchemaNode;
import dev.hardwood.writer.MapBuilder;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.AnnotatedElement;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.core.type.Argument;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.config.naming.SnakeCaseStrategy;
import io.micronaut.serde.exceptions.SerdeException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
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
    void readsOneColumnIfTheFileHasNoneOfTheProperties() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .list("list", REQUIRED, element -> element.primitive(PhysicalType.INT64, REQUIRED))
            .primitive("text", LogicalType.string(), REQUIRED)
            .primitive("other", PhysicalType.INT64, REQUIRED)
            .primitive("last", PhysicalType.INT32, REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row.setList("list", list -> { }).setString("text", "a").setLong("other", 1).setInt("last", 2));

        assertEquals(List.of(new Named(null, 3)), ParquetFixture.decode(context, Named.class, file));
        assertEquals(List.of("other"), projection(Named.class, schema));
    }

    @Test
    void openingAFileRunsNoCodeOfTheApplication() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).primitive("other", PhysicalType.INT32, REQUIRED).build();
        ByteBuffer file = file(schema, row -> row.setString("name", "Ada").setInt("other", 1));

        Counted.created = 0;
        assertEquals(List.of("name"), projection(Counted.class, schema));
        assertEquals(0, Counted.created);
        assertEquals("Ada", ParquetFixture.decode(context, Counted.class, file).getFirst().getName());
        assertEquals(1, Counted.created);

        try (ApplicationContext custom = ApplicationContext.run(Map.of("test.custom-deserializer", true))) {
            CustomDeserializer deserializer = custom.getBean(CustomDeserializer.class);
            RecordDecoder<Custom> decoder = new RecordDecoder<>(ParquetFixture.registry(custom), schema, Argument.of(Custom.class));
            assertTrue(decoder.projection().projectsAll());
            assertEquals(0, deserializer.records);
            assertEquals(List.of(new Custom("Ada 1")), ParquetFixture.decode(custom, Custom.class, file));
            assertEquals(1, deserializer.records);
        }
    }

    @Test
    void everyRecordHasAContextOfItsOwn() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).build();
        ByteBuffer file = ParquetFixture.byHand(schema, List.of("Ada", "Bob"), (row, name) -> row.setString("name", name));

        try (ApplicationContext custom = ApplicationContext.run(Map.of("test.custom-deserializer", true))) {
            CustomDeserializer deserializer = custom.getBean(CustomDeserializer.class);

            assertEquals(List.of(new Custom("Ada"), new Custom("Bob")), ParquetFixture.decode(custom, Custom.class, file));
            assertEquals(2, deserializer.contexts.size());
            assertNotSame(deserializer.contexts.get(0), deserializer.contexts.get(1));
        }
    }

    @Test
    void readsTheColumnOfEveryKindOfProperty() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("arg", PhysicalType.INT32, REQUIRED)
            .primitive("old_arg", PhysicalType.INT32, REQUIRED)
            .primitive("set_ter", PhysicalType.INT32, REQUIRED)
            .primitive("method", PhysicalType.INT32, REQUIRED)
            .primitive("field", PhysicalType.INT32, REQUIRED)
            .primitive("read_only", PhysicalType.INT32, REQUIRED)
            .primitive("ignored", PhysicalType.INT32, REQUIRED)
            .build();

        assertEquals(List.of("arg", "old_arg", "set_ter", "method", "ignored"), projection(Mixed.class, schema));
        assertEquals(List.of("field"), projection(Fields.class, schema));
        ByteBuffer file = file(schema, row -> row
            .setInt("arg", 1).setInt("old_arg", 1).setInt("set_ter", 2).setInt("method", 3).setInt("field", 4).setInt("read_only", 5).setInt("ignored", 6));
        Mixed mixed = ParquetFixture.decode(context, Mixed.class, file).getFirst();
        assertEquals(List.of(1, 2, 3, 0), List.of(mixed.arg, mixed.setter, mixed.method, mixed.ignored));
        assertEquals(4, ParquetFixture.decode(context, Fields.class, file).getFirst().field);
    }

    @Test
    void readsEveryColumnForATypeThatIsNotReadByItsProperties() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("kind", LogicalType.string(), REQUIRED)
            .primitive("city", LogicalType.string(), REQUIRED)
            .primitive("id", PhysicalType.INT32, REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row.setString("kind", "b").setString("city", "Rome").setInt("id", 1));

        assertEquals(List.of(new Second(1)), ParquetFixture.decode(context, Subtyped.class, file));
        assertEquals(List.of(new Unwrapping(1, new Address("Rome", null))), ParquetFixture.decode(context, Unwrapping.class, file));
    }

    @Test
    void anIgnoredPropertyDoesNotNeedAColumn() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).build(), row -> row.setString("name", "Ada"));

        assertEquals(List.of(new WithIgnored("Ada", 0)), ParquetFixture.decode(context, WithIgnored.class, file));

        FileSchema schema = FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).primitive("secret", PhysicalType.INT32, REQUIRED).build();
        assertEquals(List.of(new WithIgnored("Ada", 0)),
            ParquetFixture.decode(context, WithIgnored.class, file(schema, row -> row.setString("name", "Ada").setInt("secret", 1))));
    }

    @Test
    void aPropertyThatTheTypeIgnoresDoesNotNeedAColumn() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).build(), row -> row.setString("name", "Ada"));

        assertEquals(List.of(new Excluding("Ada", 0)), ParquetFixture.decode(context, Excluding.class, file));
        assertEquals(List.of(new Including("Ada", 0)), ParquetFixture.decode(context, Including.class, file));
    }

    @Test
    void theNameOfAGetterIsTheNameOfItsParameter() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("external_name", LogicalType.string(), REQUIRED).primitive("other", PhysicalType.INT32, REQUIRED).build();
        ByteBuffer file = file(schema, row -> row.setString("external_name", "Ada").setInt("other", 1));

        assertEquals("Ada", ParquetFixture.decode(context, Immutable.class, file).getFirst().getName());
        assertEquals(List.of("external_name"), projection(Immutable.class, schema));
        SerdeException e = assertThrows(SerdeException.class, () ->
            projection(Immutable.class, FileSchema.builder("x").primitive("name", LogicalType.string(), REQUIRED).build()));
        assertTrue(e.getMessage().startsWith("The file has no column [external_name]"), e.getMessage());
    }

    @Test
    void aMapWithoutARequiredKeyIsRefusedAsAnObject() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .map("value", REQUIRED, key -> key.primitive(LogicalType.string()), value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row.setMap("value", map -> map.addStringKey("other").setIntValue(1)));

        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Outer.class, file));
        assertEquals("The map in the column [value] has no key [value], which [" + AnInt.class.getName()
            + "] requires. Make the property nullable or give it a default value to read files without it", e.getMessage());
    }

    @Test
    void identifiersBelongToOneRecord() throws IOException {
        FileSchema schema = FileSchema.builder("team")
            .struct("lead", REQUIRED, lead -> lead.primitive("id", PhysicalType.INT32, REQUIRED).primitive("name", LogicalType.string(), REQUIRED))
            .primitive("deputy", PhysicalType.INT32, REQUIRED)
            .build();
        List<Team> teams = ParquetFixture.decode(context, Team.class, ParquetFixture.byHand(schema, List.of("Ada", "Bob"), (row, name) -> row
            .setStruct("lead", lead -> lead.setInt("id", 1).setString("name", name))
            .setInt("deputy", 1)));
        assertEquals("Ada", teams.getFirst().deputy().name());
        assertEquals("Bob", teams.getLast().deputy().name());

        ByteBuffer file = ParquetFixture.byHand(schema, List.of(1, 2), (row, id) -> row
            .setStruct("lead", lead -> lead.setInt("id", id).setString("name", "Ada"))
            .setInt("deputy", 1));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Team.class, file));
        assertTrue(e.getMessage().contains("Unable to resolve identifier reference [1]"), e.getMessage());
    }

    @Test
    void aMissingColumnIsRefusedBeforeTheFirstRecord() {
        FileSchema schema = FileSchema.builder("person").primitive("name", LogicalType.string(), REQUIRED).build();
        SerdeException e = assertThrows(SerdeException.class, () -> projection(Person.class, schema));

        assertEquals("The file has no column [id], which [" + Person.class.getName()
            + "] requires. Make the property nullable or give it a default value to read files without it", e.getMessage());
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
        RecordDecoder<Outer> decoder = new RecordDecoder<>(ParquetFixture.registry(context), schema, Argument.of(Outer.class));
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file)); RowReader rows = reader.rowReader()) {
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
    void namesMatchInAnyCaseIfThePropertyWithTheTypeAsksForIt() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("ID", PhysicalType.INT64, REQUIRED)
            .primitive("Name", LogicalType.string(), REQUIRED)
            .build();
        Argument<Person> type = BeanIntrospection.getIntrospection(AnyCase.class).getRequiredProperty("person", Person.class).asArgument();

        assertEquals(List.of(new Person(1, "Ada", null)),
            ParquetFixture.decode(context, type, InputFile.of(file(schema, row -> row.setLong("ID", 1).setString("Name", "Ada")))));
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
            .primitive("unsignedAsDouble", LogicalType.intType(32, false), REQUIRED)
            .primitive("byteAsFloat", LogicalType.intType(8, true), REQUIRED)
            .primitive("shortAsFloat", LogicalType.intType(16, false), REQUIRED)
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
            .setInt("unsignedAsDouble", -1)
            .setInt("byteAsFloat", -128)
            .setInt("shortAsFloat", 65_535)
            .setLong("decimal", 12)
            .setLong("integer", -1)
            .setDecimal("scaled", new BigDecimal("5.00"))
            .setDouble("number", 2.5));

        assertEquals(
            List.of(new Numbers((short) -5, 65_535, -7L, 4_294_967_295L, 1.5, 3, 4_294_967_295d, -128f, 65_535f, BigDecimal.valueOf(12), new BigInteger("18446744073709551615"), BigInteger.valueOf(5), 2.5)),
            ParquetFixture.decode(context, Numbers.class, file));
    }

    @Test
    void numbersAreNotReadAsASmallerType() {
        assertRefused("Cannot read an int from the column [value] of the type LONG", AnInt.class, PhysicalType.INT64, null, row -> row.setLong("value", 1));
        assertRefused("Cannot read an int from the column [value] of the type INT(32, unsigned)", AnInt.class, null, LogicalType.intType(32, false), row -> row.setInt("value", 1));
        assertRefused("Cannot read a byte from the column [value] of the type INT", AByte.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
        assertRefused("Cannot read a byte from the column [value] of the type INT(8, unsigned)", AByte.class, null, LogicalType.intType(8, false), row -> row.setInt("value", 1));
        assertRefused("Cannot read a float from the column [value] of the type DOUBLE", AFloat.class, PhysicalType.DOUBLE, null, row -> row.setDouble("value", 1));
        assertRefused("Cannot read a float from the column [value] of the type INT", AFloat.class, PhysicalType.INT32, null, row -> row.setInt("value", 1));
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
    void theTimestampsOfOldWritersAreRead() throws IOException {
        ByteBuffer file = oldFile("int96.parquet");
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file))) {
            assertEquals(PhysicalType.INT96, reader.getFileSchema().getColumn("value").type());
        }

        assertEquals(List.of(new Time(Instant.parse("2024-01-02T03:04:05.123456789Z")), new Time(Instant.parse("1969-12-31T23:59:59.999999999Z"))),
            ParquetFixture.decode(context, Time.class, file));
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

    @ParameterizedTest
    @ValueSource(classes = {Integer.class, Double.class, BigInteger.class, BigDecimal.class})
    void textIsNotReadAsTheNumericKeysOfAMap(Class<?> keyType) throws IOException {
        ByteBuffer map = keys(LogicalType.string(), null, entries -> {
            entries.addStringKey("1").setIntValue(1);
            entries.addStringKey("01").setIntValue(2);
        });
        FileSchema schema = FileSchema.builder("x")
            .struct("map", REQUIRED, group -> group.primitive("1", PhysicalType.INT32, REQUIRED).primitive("01", PhysicalType.INT32, REQUIRED))
            .build();
        ByteBuffer group = file(schema, row -> row.setStruct("map", columns -> columns.setInt("1", 1).setInt("01", 2)));

        assertKeysRefused("Cannot read keys of the type " + keyType.getSimpleName() + " from the map in the column [map], which has keys of the type TEXT", keyType, map);
        assertKeysRefused("Cannot read keys of the type " + keyType.getSimpleName() + " from the names in the column [map]", keyType, group);
        assertEquals(List.of(new TextKeys(Map.of("1", 1, "01", 2))), ParquetFixture.decode(context, TextKeys.class, map));
        assertEquals(List.of(new TextKeys(Map.of("1", 1, "01", 2))), ParquetFixture.decode(context, TextKeys.class, group));
    }

    @Test
    void differentKeysThatBecomeTheSameAreRefused() throws IOException {
        ByteBuffer map = keys(LogicalType.string(), null, entries -> {
            entries.addStringKey("00000000-0000-0001-0000-00000000000a").setIntValue(1);
            entries.addStringKey("00000000-0000-0001-0000-00000000000A").setIntValue(2);
        });
        FileSchema schema = FileSchema.builder("x").primitive("yes", PhysicalType.INT32, REQUIRED).primitive("on", PhysicalType.INT32, REQUIRED).build();
        ByteBuffer columns = file(schema, row -> row.setInt("yes", 1).setInt("on", 2));
        ByteBuffer numbers = keys(null, PhysicalType.INT32, entries -> {
            entries.addIntKey(2).setIntValue(1);
            entries.addIntKey(3).setIntValue(2);
        });

        assertKeysRefused("The keys [00000000-0000-0001-0000-00000000000a] and [00000000-0000-0001-0000-00000000000A] in the column [map] are the same UUID", UUID.class, map);
        assertKeysRefused("The keys [2] and [3] in the column [map] are the same Boolean", Boolean.class, numbers);
        SerdeException e = assertThrows(SerdeException.class, () ->
            ParquetFixture.decode(context, Argument.mapOf(Boolean.class, Integer.class), InputFile.of(columns)));
        assertEquals("The keys [yes] and [on] in the file are the same Boolean", e.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = PhysicalType.class, names = {"FLOAT", "DOUBLE"})
    void aDecimalHasNoNegativeZero(PhysicalType type) throws IOException {
        ByteBuffer zeros = keys(null, type, entries -> addKeys(entries, type, -0d, 0d));
        ByteBuffer numbers = keys(null, type, entries -> addKeys(entries, type, -1.5, 0d));

        assertKeysRefused("The keys [-0.0] and [0.0] in the column [map] are the same BigDecimal", BigDecimal.class, zeros);
        assertEquals(List.of(new DoubleKeys(Map.of(-0d, 1, 0d, 2))), ParquetFixture.decode(context, DoubleKeys.class, zeros));
        assertEquals(List.of(Map.of("map", Map.of(new BigDecimal("-1.5"), 1, new BigDecimal("0.0"), 2))),
            ParquetFixture.decode(context, mapWithKeys(BigDecimal.class), InputFile.of(numbers)));
    }

    private static void addKeys(MapBuilder entries, PhysicalType type, double... keys) {
        for (int i = 0; i < keys.length; i++) {
            (type == PhysicalType.FLOAT ? entries.addFloatKey((float) keys[i]) : entries.addDoubleKey(keys[i])).setIntValue(i + 1);
        }
    }

    @Test
    void textIsReadAsKeysThatAreNotNumbers() throws IOException {
        ByteBuffer map = keys(LogicalType.string(), null, entries -> {
            entries.addStringKey("NANOS").setIntValue(1);
            entries.addStringKey("DAYS").setIntValue(2);
        });

        assertEquals(List.of(Map.of("map", Map.of(ChronoUnit.NANOS, 1, ChronoUnit.DAYS, 2))),
            ParquetFixture.decode(context, mapWithKeys(ChronoUnit.class), InputFile.of(map)));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, mapWithKeys(UUID.class), InputFile.of(map)));
        assertTrue(e.getMessage().startsWith("Error converting Map key [NANOS] to target type [UUID"), e.getMessage());
    }

    private void assertKeysRefused(String message, Class<?> keyType, ByteBuffer file) {
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, mapWithKeys(keyType), InputFile.of(file)));
        assertEquals(message, e.getMessage());
    }

    private static <K> Argument<Map<String, Map<K, Integer>>> mapWithKeys(Class<K> keyType) {
        return Argument.mapOf(Argument.STRING, Argument.mapOf(keyType, Integer.class));
    }

    @Test
    void aColumnOfAnIgnoredTypeIsNotRequired() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("id", PhysicalType.INT32, REQUIRED).build();
        ByteBuffer file = file(schema, row -> row.setInt("id", 1));

        WithInternals instance = ParquetFixture.decode(context, WithInternals.class, file).getFirst();
        assertEquals(1, instance.id);
        assertNull(instance.internals);
    }

    @Test
    void aColumnNamedAtRuntimeCanBeRequired() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("column_count", PhysicalType.INT32, REQUIRED).build();
        FileSchema other = FileSchema.builder("x").primitive("count", PhysicalType.INT32, REQUIRED).primitive("column_note", LogicalType.string(), REQUIRED).build();

        assertEquals(List.of(new NamedAtRuntime(1, null)), ParquetFixture.decode(context, NamedAtRuntime.class, file(schema, row -> row.setInt("column_count", 1))));
        ByteBuffer file = file(other, row -> row.setInt("count", 1).setString("column_note", "a"));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, NamedAtRuntime.class, file));
        assertEquals("The file has no column [column_count], which [" + NamedAtRuntime.class.getName()
            + "] requires. Make the property nullable or give it a default value to read files without it", e.getMessage());
    }

    @Test
    void theTypeParametersOfAnObjectAreNotThoseOfAMap() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .map("value", REQUIRED, key -> key.primitive(PhysicalType.BOOLEAN), value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        ByteBuffer file = file(schema, row -> row.setMap("value", map -> {
            map.addBooleanKey(true).setIntValue(1);
            map.addBooleanKey(false).setIntValue(2);
        }));

        assertEquals(List.of(new Answers(new Pair<>(1, 2))), ParquetFixture.decode(context, Answers.class, file));
    }

    @Test
    void differentKeysStayDifferent() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .map("map", REQUIRED, key -> key.primitive(PhysicalType.INT32), value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        // The same number as a float
        ByteBuffer file = file(schema, row -> row.setMap("map", map -> {
            map.addIntKey(16_777_216).setIntValue(1);
            map.addIntKey(16_777_217).setIntValue(2);
        }));

        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, FloatKeys.class, file));
        assertEquals("Cannot read keys of the type Float from the map in the column [map], which has keys of the type INT", e.getMessage());
        assertEquals(List.of(new DoubleKeys(Map.of(16_777_216d, 1, 16_777_217d, 2))), ParquetFixture.decode(context, DoubleKeys.class, file));
    }

    @Test
    void keysAreReadAsAnyTypeThatHoldsThem() throws IOException {
        ByteBuffer shorts = keys(LogicalType.intType(16, false), null, map -> map.addIntKey(65_535).setIntValue(1));
        assertEquals(List.of(new FloatKeys(Map.of(65_535f, 1))), ParquetFixture.decode(context, FloatKeys.class, shorts));

        ByteBuffer floats = keys(null, PhysicalType.FLOAT, map -> map.addKey(0.1f).setIntValue(1));
        assertEquals(List.of(new FloatKeys(Map.of(0.1f, 1))), ParquetFixture.decode(context, FloatKeys.class, floats));
        assertEquals(List.of(new DoubleKeys(Map.of((double) 0.1f, 1))), ParquetFixture.decode(context, DoubleKeys.class, floats));

        ByteBuffer doubles = keys(null, PhysicalType.DOUBLE, map -> map.addKey(0.1).setIntValue(1));
        assertEquals(List.of(new DoubleKeys(Map.of(0.1, 1))), ParquetFixture.decode(context, DoubleKeys.class, doubles));
        assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, FloatKeys.class, doubles));

        ByteBuffer dates = keys(LogicalType.date(), null, map -> map.addKey(LocalDate.EPOCH).setIntValue(1));
        assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, DoubleKeys.class, dates));
    }

    /**
     * Hardwood does not write what old writers do. These files come from the ExampleParquetWriter of
     * parquet-hadoop 1.15.1.
     */
    private static ByteBuffer oldFile(String name) throws IOException {
        try (InputStream resource = Objects.requireNonNull(RecordDecoderTest.class.getResourceAsStream("/" + name))) {
            return ByteBuffer.wrap(resource.readAllBytes());
        }
    }

    private static ByteBuffer keys(@Nullable LogicalType logicalType, @Nullable PhysicalType physicalType, Consumer<MapBuilder> filler) throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .map("map", REQUIRED, key -> {
                if (logicalType == null) {
                    key.primitive(physicalType);
                } else {
                    key.primitive(logicalType);
                }
            }, value -> value.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        return file(schema, row -> row.setMap("map", filler));
    }

    @Test
    void aRepeatedFieldIsAList() throws IOException {
        ByteBuffer file = oldFile("repeated.parquet");
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file))) {
            assertEquals(List.of(RepetitionType.REPEATED, RepetitionType.REPEATED),
                reader.getFileSchema().getRootNode().children().stream().map(SchemaNode::repetitionType).toList());
        }

        assertEquals(List.of(
            new Repeated(List.of(1, 2, 3), List.of(new Place("Oslo", 150), new Place("Berlin", null))),
            new Repeated(List.of(), List.of()),
            new Repeated(List.of(4), List.of(new Place("Paris", 75001)))
        ), ParquetFixture.decode(context, Repeated.class, file));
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
    void binaryDataIsNotReused() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("value", PhysicalType.BYTE_ARRAY, REQUIRED).build();
        List<Data> records = ParquetFixture.decode(context, Data.class, ParquetFixture.byHand(schema, List.of(1, 2), (row, i) ->
            row.setBinary("value", new byte[] {i.byteValue(), 7})));

        assertArrayEquals(new byte[] {1, 7}, records.getFirst().value());
        records.getFirst().value()[1] = 0;
        assertArrayEquals(new byte[] {2, 7}, records.getLast().value());
    }

    @Test
    void optionalPropertiesCanBeMissing() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("other", PhysicalType.INT32, REQUIRED).build(), row -> row.setInt("other", 1));
        Optionals optionals = ParquetFixture.decode(context, Optionals.class, file).getFirst();

        assertEquals(Optional.empty(), optionals.text());
        assertNull(optionals.number());
    }

    @Test
    void dottedTopLevelColumnFallsBackToAllProjection() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("home.id", PhysicalType.INT64, REQUIRED)
            .primitive("unused", LogicalType.string(), REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row.setLong("home.id", 42).setString("unused", "skip"));

        List<Dotted> records = ParquetFixture.decode(context, Dotted.class, file);
        assertEquals(List.of(new Dotted(42)), records);
        assertTrue(new RecordDecoder<>(ParquetFixture.registry(context), schema, Argument.of(Dotted.class)).projection().projectsAll());
    }

    @Test
    void getterLevelNullableAllowsMissingColumn() throws IOException {
        ByteBuffer file = file(FileSchema.builder("x").primitive("other", PhysicalType.INT32, REQUIRED).build(), row -> row.setInt("other", 1));
        GetterNullable value = ParquetFixture.decode(context, GetterNullable.class, file).getFirst();
        assertNull(value.getLabel());
    }

    @Test
    void deeplyNestedSchemaExceedingLimitIsRefused() {
        FileSchema schema = FileSchema.builder("deep")
            .struct("a", REQUIRED, a -> a.struct("b", REQUIRED, b -> b.primitive("v", PhysicalType.INT32, REQUIRED)))
            .build();
        try (ApplicationContext shallow = ApplicationContext.run(Map.of("micronaut.serde.maximum-nesting-depth", 2))) {
            SerdeException e = assertThrows(SerdeException.class,
                () -> new RecordDecoder<>(ParquetFixture.registry(shallow), schema, Argument.mapOf(String.class, Object.class)));
            assertTrue(e.getMessage().contains("maximum nesting depth"), e.getMessage());
        }
    }

    @Test
    void utcTimeColumnIsRefusedAsLocalTime() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("value", LogicalType.time(true, LogicalType.TimeUnit.MICROS), REQUIRED)
            .build();
        ByteBuffer file = file(schema, row -> row.setTime("value", java.time.LocalTime.NOON));
        assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, LocalTimeHolder.class, file));
    }

    @Test
    void emptyProjectedStructReadsMultipleRows() throws IOException {
        FileSchema schema = FileSchema.builder("x")
            .primitive("id", PhysicalType.INT32, REQUIRED)
            .primitive("unused", LogicalType.string(), REQUIRED)
            .build();
        ByteBuffer file = ParquetFixture.byHand(schema, List.of(1, 2, 3), (row, i) -> row.setInt("id", i).setString("unused", "x" + i));
        List<Named> records = ParquetFixture.decode(context, Named.class, file);
        assertEquals(List.of(new Named(null, 3), new Named(null, 3), new Named(null, 3)), records);
    }

    @Serdeable
    record Dotted(@JsonProperty("home.id") long homeId) {
    }

    @Serdeable
    record LocalTimeHolder(java.time.LocalTime value) {
    }

    @Serdeable
    static final class GetterNullable {
        private final @Nullable String label;

        GetterNullable(String label) {
            this.label = label;
        }

        public @Nullable String getLabel() {
            return label;
        }
    }

    private <T> void assertRefused(String message, Class<T> type, @Nullable PhysicalType physicalType, @Nullable LogicalType logicalType, Consumer<StructBuilder> filler) {
        FileSchema.Builder schema = FileSchema.builder("x");
        FileSchema file = (logicalType == null ? schema.primitive("value", physicalType, REQUIRED) : schema.primitive("value", logicalType, REQUIRED)).build();
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, type, file(file, filler)));

        assertEquals(message, e.getMessage());
    }

    private List<String> projection(Class<?> type, FileSchema schema) throws IOException {
        return new RecordDecoder<>(ParquetFixture.registry(context), schema, Argument.of(type)).projection().getProjectedColumnNames();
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
    record Numbers(short aShort, int anInt, long aLong, long unsigned, double aDouble, double intAsDouble, double unsignedAsDouble,
                   float byteAsFloat, float shortAsFloat, BigDecimal decimal, BigInteger integer, BigInteger scaled, Number number) {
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
    record FloatKeys(Map<Float, Integer> map) {
    }

    @Serdeable
    record DoubleKeys(Map<Double, Integer> map) {
    }

    @Serdeable
    record TextKeys(Map<String, Integer> map) {
    }

    @Serdeable
    @JsonIgnoreType
    record Internals(String state) {
    }

    @Serdeable
    static class WithInternals {
        private final int id;
        private final Internals internals;

        @JsonCreator
        WithInternals(@JsonProperty("id") int id, @JsonProperty("internals") Internals internals) {
            this.id = id;
            this.internals = internals;
        }

        public int getId() {
            return id;
        }

        public Internals getInternals() {
            return internals;
        }
    }

    @Serdeable(naming = ColumnStrategy.class)
    record NamedAtRuntime(int count, @Nullable String note) {
    }

    @Singleton
    static class ColumnStrategy implements PropertyNamingStrategy {
        @Override
        public String translate(AnnotatedElement element) {
            return "column_" + element.getName();
        }
    }

    @Serdeable
    record Pair<A, B>(@JsonProperty("true") A yes, @JsonProperty("false") B no) {
    }

    @Serdeable
    record Answers(Pair<Integer, Integer> value) {
    }

    @Serdeable
    record AnyCase(@JsonFormat(with = JsonFormat.Feature.ACCEPT_CASE_INSENSITIVE_PROPERTIES) Person person) {
    }

    @Serdeable
    record WithIgnored(String name, @JsonIgnore int secret) {
    }

    @Serdeable
    @JsonIgnoreProperties("secret")
    record Excluding(String name, int secret) {
    }

    @Serdeable
    @JsonIncludeProperties("name")
    record Including(String name, int secret) {
    }

    @Serdeable
    static final class Immutable {
        private final String name;

        Immutable(String name) {
            this.name = name;
        }

        @JsonProperty("external_name")
        public String getName() {
            return name;
        }
    }

    @Serdeable
    record Team(Member lead, @JsonIdentityReference(alwaysAsId = true) Member deputy) {
    }

    @Serdeable
    @JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
    record Member(int id, String name) {
    }

    @Serdeable
    record Unwrapping(int id, @JsonUnwrapped Address home) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes(@JsonSubTypes.Type(value = Second.class, name = "b"))
    sealed interface Subtyped {
    }

    @Serdeable
    record Second(int id) implements Subtyped {
    }

    @Serdeable
    record Custom(String name) {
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
    record Repeated(List<Integer> values, List<Place> places) {
    }

    @Serdeable
    record Place(String city, @Nullable Integer zip) {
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
    static class Counted {
        static int created;

        private String name = "";

        Counted() {
            created++;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Serdeable
    @Introspected(accessKind = Introspected.AccessKind.FIELD)
    static class Fields {
        public int field;
    }

    @Serdeable(naming = SnakeCaseStrategy.class)
    static class Mixed {
        final int arg;
        int setter;
        int method;
        int ignored;

        @JsonCreator
        Mixed(@JsonProperty("arg") @JsonAlias("old_arg") int arg) {
            this.arg = arg;
        }

        public int getArg() {
            return arg;
        }

        public void setSetTer(int setter) {
            this.setter = setter;
        }

        @JsonSetter("method")
        public void assign(int method) {
            this.method = method;
        }

        public int getReadOnly() {
            return 0;
        }

        @JsonIgnore
        public void setIgnored(int ignored) {
            this.ignored = ignored;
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
    @Requires(property = "test.custom-deserializer")
    static class CustomDeserializer implements Deserializer<Custom> {
        private final List<DecoderContext> contexts = new ArrayList<>();
        private int records;

        @Override
        public Custom deserialize(Decoder decoder, DecoderContext context, Argument<? super Custom> type) throws IOException {
            records++;
            contexts.add(context);
            StringBuilder values = new StringBuilder();
            try (Decoder object = decoder.decodeObject(type)) {
                while (object.decodeKey() != null) {
                    values.append(values.isEmpty() ? "" : " ").append(object.decodeArbitrary());
                }
            }
            return new Custom(values.toString());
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
