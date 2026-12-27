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

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.annotation.JsonView;
import dev.hardwood.metadata.LogicalType.TimeUnit;
import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.ListBuilder;
import dev.hardwood.writer.StructBuilder;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The encoder has to produce the same bytes as code written by hand for the type, and the decoder has to
 * read the same records again. Both with the serializers that are generated at compile time and with those
 * that inspect the type at runtime.
 */
class RoundTripTest {

    private static final Instant INSTANT = Instant.parse("2024-02-29T12:34:56.123456Z");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nestedRecords(boolean runtimeSerializers) throws IOException {
        List<Person> people = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            people.add(person(i));
        }

        assertSameAsByHand(runtimeSerializers, Person.class, people, RoundTripTest::fill);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void scalars(boolean runtimeSerializers) throws IOException {
        Scalars scalars = new Scalars(true, (byte) -1, (short) 2, 3, 4L, 5.5f, 6.5d, 'c', "text", Color.RED, new UUID(1, 2),
            new byte[] {1, 2}, LocalDate.of(1969, 12, 31), LocalTime.of(1, 2, 3), LocalDateTime.of(2024, 1, 2, 3, 4, 5), INSTANT,
            OffsetDateTime.ofInstant(INSTANT, ZoneOffset.ofHours(2)), ZonedDateTime.ofInstant(INSTANT, ZoneId.of("Europe/Berlin")),
            Duration.ofSeconds(1, 5), new BigDecimal("12.5"), BigInteger.TWO, new Code("x"));

        assertSameAsByHand(runtimeSerializers, Scalars.class, List.of(scalars), (row, value) -> row
            .setBoolean("aBoolean", true)
            .setInt("aByte", -1)
            .setInt("aShort", 2)
            .setInt("anInt", 3)
            .setLong("aLong", 4)
            .setFloat("aFloat", 5.5f)
            .setDouble("aDouble", 6.5)
            .setString("aChar", "c")
            .setString("text", "text")
            .setString("color", "RED")
            .setUuid("uuid", new UUID(1, 2))
            .setBinary("binary", new byte[] {1, 2})
            .setDate("date", LocalDate.of(1969, 12, 31))
            .setTime("time", LocalTime.of(1, 2, 3))
            .setLocalTimestamp("dateTime", LocalDateTime.of(2024, 1, 2, 3, 4, 5))
            .setTimestamp("instant", INSTANT)
            .setTimestamp("offset", INSTANT)
            .setTimestamp("zoned", INSTANT)
            .setLong("duration", 1_000_000_005L)
            .setDecimal("decimal", new BigDecimal("12.5"))
            .setDecimal("integer", BigDecimal.TWO)
            .setString("code", "x"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingValuesAreNull(boolean runtimeSerializers) throws IOException {
        List<Optionals> records = List.of(
            new Optionals(null, null, Optional.empty(), OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty(), null, List.of(), null),
            new Optionals(1, "", Optional.of("b"), OptionalInt.of(2), OptionalLong.of(3), OptionalDouble.of(4), List.of(), Arrays.asList("c", null), "d")
        );

        assertSameAsByHand(runtimeSerializers, Optionals.class, records, (row, value) -> {
            if (value.number() == null) {
                row.setList("elements", list -> { });
            } else {
                // The empty text is left out by the rule of that property alone
                row.setInt("number", 1)
                    .setString("optional", "b")
                    .setInt("optionalInt", 2)
                    .setLong("optionalLong", 3)
                    .setDouble("optionalDouble", 4)
                    .setList("list", list -> { })
                    .setList("elements", list -> list.addString("c").addNull())
                    .setString("renamed_column", "d");
            }
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void valuesInListsAndArrays(boolean runtimeSerializers) throws IOException {
        Lists lists = new Lists(new boolean[] {true, false}, new int[] {1, 2}, List.of(3L), new float[] {4}, new double[] {5}, new String[] {"a", "b"},
            List.of(Color.BLUE), List.of(new byte[] {1}), List.of(LocalDate.EPOCH), List.of(LocalTime.NOON), List.of(LocalDateTime.of(2024, 1, 1, 0, 0)),
            List.of(INSTANT), List.of(new BigDecimal("1.25")), List.of(new UUID(3, 4)), List.of(List.of(1, 2), List.of()),
            List.of(Map.of("k", 1)), new float[] {1, 2, 3});

        assertSameAsByHand(runtimeSerializers, Lists.class, List.of(lists), (row, value) -> row
            .setList("booleans", list -> list.addBoolean(true).addBoolean(false))
            .setList("ints", list -> list.addInt(1).addInt(2))
            .setList("longs", list -> list.addLong(3))
            .setList("floats", list -> list.addFloat(4))
            .setList("doubles", list -> list.addDouble(5))
            .setList("strings", list -> list.addString("a").addString("b"))
            .setList("colors", list -> list.addString("BLUE"))
            .setList("binaries", list -> list.addBinary(new byte[] {1}))
            .setList("dates", list -> list.addDate(LocalDate.EPOCH))
            .setList("times", list -> list.addTime(LocalTime.NOON))
            .setList("dateTimes", list -> list.addLocalTimestamp(LocalDateTime.of(2024, 1, 1, 0, 0)))
            .setList("instants", list -> list.addTimestamp(INSTANT))
            .setList("decimals", list -> list.addDecimal(new BigDecimal("1.25")))
            .setList("uuids", list -> list.addUuid(new UUID(3, 4)))
            .setList("matrix", list -> list.addList(inner -> inner.addInt(1).addInt(2)).addList(inner -> { }))
            .setList("maps", list -> list.addMap(map -> map.addStringKey("k").setIntValue(1)))
            .setList("vector", list -> list.addFloat(1).addFloat(2).addFloat(3)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void valuesInMaps(boolean runtimeSerializers) throws IOException {
        Map<String, @Nullable Boolean> booleans = new LinkedHashMap<>();
        booleans.put("a", true);
        booleans.put("b", null);
        Maps maps = new Maps(booleans, Map.of(1, 2), Map.of(3L, 4L), Map.of(Color.RED, 5f), Map.of(LocalDate.EPOCH, 6d), Map.of(new UUID(5, 6), "a"),
            Map.of("k", new byte[] {1}), Map.of("k", LocalDate.EPOCH), Map.of("k", LocalTime.NOON), Map.of("k", LocalDateTime.of(2024, 1, 1, 0, 0)),
            Map.of("k", INSTANT), Map.of("k", new BigDecimal("1.25")), Map.of("k", new UUID(7, 8)), Map.of("k", new Address("Rome", null)),
            Map.of("k", List.of(1)), Map.of("k", Map.of("l", 2)));

        assertSameAsByHand(runtimeSerializers, Maps.class, List.of(maps), (row, value) -> row
            .setMap("booleans", map -> {
                map.addStringKey("a").setBooleanValue(true);
                map.addStringKey("b").setNullValue();
            })
            .setMap("ints", map -> map.addIntKey(1).setIntValue(2))
            .setMap("longs", map -> map.addLongKey(3).setLongValue(4))
            .setMap("floats", map -> map.addStringKey("RED").setFloatValue(5))
            .setMap("doubles", map -> map.addDateKey(LocalDate.EPOCH).setDoubleValue(6))
            .setMap("strings", map -> map.addUuidKey(new UUID(5, 6)).setStringValue("a"))
            .setMap("binaries", map -> map.addStringKey("k").setBinaryValue(new byte[] {1}))
            .setMap("dates", map -> map.addStringKey("k").setDateValue(LocalDate.EPOCH))
            .setMap("times", map -> map.addStringKey("k").setTimeValue(LocalTime.NOON))
            .setMap("dateTimes", map -> map.addStringKey("k").setLocalTimestampValue(LocalDateTime.of(2024, 1, 1, 0, 0)))
            .setMap("instants", map -> map.addStringKey("k").setTimestampValue(INSTANT))
            .setMap("decimals", map -> map.addStringKey("k").setDecimalValue(new BigDecimal("1.25")))
            .setMap("uuids", map -> map.addStringKey("k").setUuidValue(new UUID(7, 8)))
            .setMap("structs", map -> map.addStringKey("k").setStructValue(address -> address.setString("city", "Rome")))
            .setMap("lists", map -> map.addStringKey("k").setListValue(list -> list.addInt(1)))
            .setMap("maps", map -> map.addStringKey("k").setMapValue(inner -> inner.addStringKey("l").setIntValue(2))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void timesAreTruncatedToTheUnitOfTheColumn(boolean runtimeSerializers) throws IOException {
        Instant instant = Instant.parse("1969-12-31T23:59:59.123456789Z");
        LocalDateTime dateTime = LocalDateTime.of(2024, 1, 2, 3, 4, 5, 123_456_789);
        Times times = new Times(instant, instant, instant, dateTime, dateTime.toLocalTime(), dateTime.toLocalDate());

        assertSameAsByHand(runtimeSerializers, Times.class, List.of(times), (row, value) -> row
            .setTimestamp("millis", Instant.parse("1969-12-31T23:59:59.123Z"))
            .setTimestamp("micros", Instant.parse("1969-12-31T23:59:59.123456Z"))
            .setTimestamp("nanos", instant)
            .setLocalTimestamp("dateTime", dateTime.withNano(123_000_000))
            .setTime("time", LocalTime.of(3, 4, 5, 123_456_000))
            .setDate("formatted", dateTime.toLocalDate()));
    }

    @Test
    void theCallerCanReuseAnArray() throws IOException {
        byte[] shared = {1};
        Binaries record = new Binaries(shared, List.of(shared));
        InMemoryOutputFile file = OutputFile.inMemory();
        FileSchema schema;
        try (ApplicationContext context = ApplicationContext.run()) {
            schema = ParquetFixture.schema(context, Binaries.class);
            RecordEncoder<Binaries> encoder = new RecordEncoder<>(ParquetFixture.registry(context), schema, Argument.of(Binaries.class));
            try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema)) {
                encoder.write(writer.rowWriter(), record);
                shared[0] = 2;
                encoder.write(writer.rowWriter(), record);
            }
        }

        assertEquals(
            ParquetFixture.byHand(schema, List.of((byte) 1, (byte) 2), (row, value) -> row
                .setBinary("data", new byte[] {value})
                .setList("list", list -> list.addBinary(new byte[] {value}))),
            file.buffer());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theSettingsForJsonDoNotChangeTheFile(boolean runtimeSerializers) throws IOException {
        List<Person> people = List.of(person(1), person(4));
        Map<String, Object> settings = Map.of(
            "micronaut.serde.serialization.disable-generated-serializer", runtimeSerializers,
            "micronaut.serde.serialization.inclusion", "NON_DEFAULT",
            "micronaut.serde.serialization.sort-properties-alphabetically", true,
            "micronaut.serde.serialization.write-single-elem-arrays-unwrapped", true,
            "micronaut.serde.property-naming-strategy-name", "SNAKE_CASE",
            "micronaut.serde.time-write-shape", "INTEGER",
            "micronaut.serde.date-format", "yyyy"
        );
        try (ApplicationContext context = ApplicationContext.run(settings)) {
            ObjectMapper json = context.getBean(ObjectMapper.class);
            String before = json.writeValueAsString(people);

            ByteBuffer file = ParquetFixture.encode(context, Person.class, people);

            assertEquals(ParquetFixture.byHand(ParquetFixture.schema(context, Person.class), people, RoundTripTest::fill), file);
            assertEquals(before, json.writeValueAsString(people));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFormatDoesNotChangeTheColumnOfADate(boolean runtimeSerializers) throws IOException {
        Formats formats = new Formats(LocalDate.EPOCH, INSTANT, LocalTime.NOON);

        assertSameAsByHand(runtimeSerializers, Formats.class, List.of(formats), (row, value) -> row
            .setDate("object", LocalDate.EPOCH)
            .setTimestamp("text", INSTANT)
            .setTime("array", LocalTime.NOON));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPropertyOfAnotherViewIsNull(boolean runtimeSerializers) throws IOException {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.serde.serialization.disable-generated-serializer", runtimeSerializers,
            "micronaut.serde.deserialization.disable-generated-deserializer", runtimeSerializers))) {
            FileSchema schema = ParquetFixture.schema(context, Account.class);
            List<Account> accounts = List.of(new Account("a", "secret"));

            assertEquals(
                ParquetFixture.byHand(schema, accounts, (row, value) -> row.setString("name", "a").setString("notes", "secret")),
                ParquetFixture.encode(context, Account.class, schema, Views.Internal.class, accounts));
            assertEquals(
                ParquetFixture.byHand(schema, accounts, (row, value) -> row.setString("name", "a").setNull("notes")),
                ParquetFixture.encode(context, Account.class, schema, Views.Public.class, accounts));

            Argument<Account> type = Argument.of(Account.class);
            InputFile file = InputFile.of(ParquetFixture.encode(context, Account.class, accounts));
            assertEquals(accounts, ParquetFixture.decode(context, type, Views.Internal.class, file));
            assertEquals(List.of(new Account("a", null)), ParquetFixture.decode(context, type, Views.Public.class, file));
        }
    }

    private static <T> void assertSameAsByHand(boolean runtimeSerializers, Class<T> type, List<T> records, BiConsumer<StructBuilder, T> filler) throws IOException {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.serde.serialization.disable-generated-serializer", runtimeSerializers,
            "micronaut.serde.deserialization.disable-generated-deserializer", runtimeSerializers))) {
            FileSchema schema = ParquetFixture.schema(context, type);

            ByteBuffer file = ParquetFixture.encode(context, type, records);
            assertEquals(ParquetFixture.byHand(schema, records, filler), file);
            // Records with arrays are not equal to each other, so compare what is written for them
            assertEquals(file, ParquetFixture.encode(context, type, ParquetFixture.decode(context, type, file)));
        }
    }

    private static Person person(int i) {
        return new Person(
            i,
            "name" + i,
            i % 3 == 0 ? null : LocalDate.of(2020, 1, 1).plusDays(i),
            i % 4 == 0 ? null : i % 4 == 1 ? List.of() : List.of("+49 " + i, "+1 " + i),
            i % 5 == 0 ? null : new Address("Berlin", i % 2 == 0 ? null : "10115"),
            List.of(new Address("Rome", null), new Address("Oslo", "0150")),
            i % 2 == 0 ? Color.RED : Color.BLUE
        );
    }

    private static void fill(StructBuilder row, Person person) {
        row.setLong("id", person.id()).setString("name", person.name());
        if (person.hired() != null) {
            row.setDate("hired", person.hired());
        }
        if (person.phones() != null) {
            row.setList("phones", list -> person.phones().forEach(list::addString));
        }
        if (person.address() != null) {
            row.setStruct("address", address -> fill(address, person.address()));
        }
        row.setList("previous", list -> person.previous().forEach(previous -> addAddress(list, previous)));
        row.setString("color", person.color().name());
    }

    private static void addAddress(ListBuilder list, Address address) {
        list.addStruct(struct -> fill(struct, address));
    }

    private static void fill(StructBuilder row, Address address) {
        row.setString("city", address.city());
        if (address.zip() != null) {
            row.setString("zip", address.zip());
        }
    }

    enum Color {
        RED, BLUE
    }

    @Serdeable
    record Address(String city, @Nullable String zip) {
    }

    @Serdeable
    record Code(@JsonValue String value) {
    }

    @Serdeable
    @ParquetSchema
    record Person(long id,
                  String name,
                  @Nullable LocalDate hired,
                  @Nullable List<String> phones,
                  @Nullable Address address,
                  List<Address> previous,
                  Color color) {
    }

    @Serdeable
    @ParquetSchema
    record Scalars(boolean aBoolean, byte aByte, short aShort, int anInt, long aLong, float aFloat, double aDouble, char aChar, String text,
                   Color color, UUID uuid, byte[] binary, LocalDate date, LocalTime time, LocalDateTime dateTime, Instant instant,
                   OffsetDateTime offset, ZonedDateTime zoned, Duration duration, @ParquetField(precision = 10, scale = 2) BigDecimal decimal,
                   @ParquetField(precision = 20) BigInteger integer, Code code) {
    }

    @Serdeable
    @ParquetSchema
    record Optionals(@Nullable Integer number,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable String text,
                     Optional<String> optional,
                     OptionalInt optionalInt,
                     OptionalLong optionalLong,
                     OptionalDouble optionalDouble,
                     @Nullable List<String> list,
                     List<@Nullable String> elements,
                     @JsonProperty("renamed_column") @Nullable String renamed) {
    }

    @Serdeable
    @ParquetSchema
    record Lists(boolean[] booleans, int[] ints, List<Long> longs, float[] floats, double[] doubles, String[] strings, List<Color> colors,
                 List<byte[]> binaries, List<LocalDate> dates, List<LocalTime> times, List<LocalDateTime> dateTimes, List<Instant> instants,
                 List<@ParquetField(precision = 10, scale = 2) BigDecimal> decimals, List<UUID> uuids, List<List<Integer>> matrix,
                 List<Map<String, Integer>> maps, @ParquetField(dimensions = 3) float[] vector) {
    }

    @Serdeable
    @ParquetSchema
    record Maps(Map<String, @Nullable Boolean> booleans, Map<Integer, Integer> ints, Map<Long, Long> longs, Map<Color, Float> floats,
                Map<LocalDate, Double> doubles, Map<UUID, String> strings, Map<String, byte[]> binaries, Map<String, LocalDate> dates,
                Map<String, LocalTime> times, Map<String, LocalDateTime> dateTimes, Map<String, Instant> instants,
                Map<String, @ParquetField(precision = 10, scale = 2) BigDecimal> decimals, Map<String, UUID> uuids,
                Map<String, Address> structs, Map<String, List<Integer>> lists, Map<String, Map<String, Integer>> maps) {
    }

    interface Views {
        interface Public {
        }

        interface Internal {
        }
    }

    @Serdeable
    @ParquetSchema
    record Formats(@JsonFormat(shape = JsonFormat.Shape.OBJECT) LocalDate object,
                   @JsonFormat(shape = JsonFormat.Shape.STRING) Instant text,
                   @JsonFormat(shape = JsonFormat.Shape.ARRAY) LocalTime array) {
    }

    @Serdeable
    @ParquetSchema
    record Account(String name, @JsonView(Views.Internal.class) @Nullable String notes) {
    }

    @Serdeable
    @ParquetSchema
    record Binaries(byte[] data, List<byte[]> list) {
    }

    @Serdeable
    @ParquetSchema
    record Times(@ParquetField(unit = TimeUnit.MILLIS) Instant millis,
                 Instant micros,
                 @ParquetField(unit = TimeUnit.NANOS) Instant nanos,
                 @ParquetField(unit = TimeUnit.MILLIS) LocalDateTime dateTime,
                 LocalTime time,
                 @JsonFormat(pattern = "yyyy") LocalDate formatted) {
    }
}
