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

import com.fasterxml.jackson.annotation.JsonValue;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.exceptions.SerdeException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordEncoderFailureTest {

    private static final RepetitionType REQUIRED = RepetitionType.REQUIRED;

    @Test
    void theSettingsSelectTheSerializerAndDeserializer() throws IOException {
        assertNotEquals(serializer(true), serializer(false));
        assertNotEquals(deserializer(true), deserializer(false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aColumnThatTheSchemaDoesNotHave(boolean runtimeSerializers) {
        FileSchema schema = FileSchema.builder("trip")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .list("stops", REQUIRED, e -> e.struct(REQUIRED, s -> s.primitive("city", LogicalType.string(), REQUIRED)))
            .build();

        assertFails("The Parquet schema [trip] has no column [stops.arrival]", runtimeSerializers, schema);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aColumnOfAnotherType(boolean runtimeSerializers) {
        FileSchema schema = FileSchema.builder("trip")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .list("stops", REQUIRED, e -> e.struct(REQUIRED, s -> s
                .primitive("city", LogicalType.string(), REQUIRED)
                .primitive("arrival", LogicalType.string(), REQUIRED)))
            .build();

        assertFails("Cannot write a date to the column [stops.arrival] of the type TEXT", runtimeSerializers, schema);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aGroupInsteadOfAList(boolean runtimeSerializers) {
        FileSchema schema = FileSchema.builder("trip")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .struct("stops", REQUIRED, s -> s.primitive("city", LogicalType.string(), REQUIRED))
            .build();

        assertFails("Cannot write an array to the column [stops] of the type group", runtimeSerializers, schema);
    }

    @Test
    void aColumnOfATypeThatCannotBeWritten() {
        FileSchema schema = FileSchema.builder("trip").primitive("id", LogicalType.interval(), REQUIRED).build();

        assertFails("Cannot write a long to the column [id] of the type INTERVAL", false, schema);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMissingRequiredValue(boolean runtimeSerializers) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () ->
            encode(runtimeSerializers, Trip.class, null, new Trip(1, List.of(new Stop(null, LocalDate.EPOCH)))));

        assertTrue(e.getMessage().contains("stops.list.element.city"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMapWithoutAKey(boolean runtimeSerializers) {
        Map<String, @Nullable Integer> scores = new LinkedHashMap<>();
        scores.put("a", null);
        scores.put(null, null);
        SerdeException e = assertThrows(SerdeException.class, () -> encode(runtimeSerializers, Game.class, null, new Game(scores)));

        assertEquals("The map in the column [scores] has an entry without a key, which Parquet requires", e.getMessage());
    }

    @Test
    void aDecimalThatDoesNotFit() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () ->
            encode(false, Price.class, null, new Price(new BigDecimal("1.234"))));

        assertTrue(e.getMessage().contains("amount"), e.getMessage());
    }

    @Test
    void aRecordThatIsNotAnObject() {
        FileSchema schema = FileSchema.builder("code").primitive("value", LogicalType.string(), REQUIRED).build();
        SerdeException e = assertThrows(SerdeException.class, () -> encode(false, Code.class, schema, new Code("a")));

        assertEquals("Cannot write text as a record of a Parquet file. A record has to be an object", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theSerializerOfTheApplicationApplies(boolean runtimeSerializers) throws IOException {
        Map<String, Object> settings = settings(runtimeSerializers, "test.date-serializer", true);
        try (ApplicationContext context = ApplicationContext.run(settings)) {
            Trip trip = new Trip(1, List.of(new Stop("Rome", LocalDate.EPOCH)));
            FileSchema schema = FileSchema.builder("trip")
                .primitive("id", PhysicalType.INT64, REQUIRED)
                .list("stops", REQUIRED, e -> e.struct(REQUIRED, s -> s
                    .primitive("city", LogicalType.string(), REQUIRED)
                    .primitive("arrival", LogicalType.string(), REQUIRED)))
                .build();

            assertEquals(
                ParquetFixture.byHand(schema, List.of(trip), (row, value) -> row
                    .setLong("id", 1)
                    .setList("stops", list -> list.addStruct(stop -> stop.setString("city", "Rome").setString("arrival", "day 0")))),
                ParquetFixture.encode(context, Trip.class, schema, List.of(trip)));
        }
    }

    @Test
    void theRegistryIsNotSharedWithOtherFormats() throws IOException {
        try (ApplicationContext context = ApplicationContext.run()) {
            ParquetFixture.encode(context, Trip.class, List.of(new Trip(1, List.of(new Stop("Rome", LocalDate.EPOCH)))));

            assertEquals(1, context.getBeansOfType(SerdeRegistry.class).size());
            assertEquals("\"1970-01-01\"", context.getBean(ObjectMapper.class).writeValueAsString(LocalDate.EPOCH));
        }
    }

    @Test
    void schemaExceedingMaximumNestingDepthIsRefused() {
        FileSchema schema = FileSchema.builder("deep")
            .struct("a", REQUIRED, a -> a.struct("b", REQUIRED, b -> b.primitive("v", PhysicalType.INT32, REQUIRED)))
            .build();
        SerdeException e = assertThrows(SerdeException.class, () -> new ParquetEncoder(schema, null, 2));
        assertTrue(e.getMessage().contains("maximum nesting depth"), e.getMessage());
    }

    @Test
    void utcTimeColumnIsUnsupportedForLocalTime() throws SerdeException {
        FileSchema schema = FileSchema.builder("utcTime")
            .primitive("at", LogicalType.time(true, LogicalType.TimeUnit.MICROS), REQUIRED)
            .build();
        assertEquals(ColumnNode.Kind.UNSUPPORTED, ((ColumnNode.Leaf) ((ColumnNode.Struct) ColumnNode.of(schema.getRootNode())).columns[0]).kind());
    }

    @Test
    void malformedEncoderSequencesThrowSerdeException() throws IOException {
        FileSchema schema = FileSchema.builder("trip")
            .primitive("id", PhysicalType.INT64, RepetitionType.OPTIONAL)
            .map("m", RepetitionType.OPTIONAL, k -> k.primitive(LogicalType.string()), v -> v.primitive(PhysicalType.INT32, REQUIRED))
            .build();
        ParquetEncoder encoder = new ParquetEncoder(schema, null);

        assertThrows(SerdeException.class, () -> encoder.encodeKey("id"));
        assertThrows(SerdeException.class, encoder::finishStructure);

        try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.inMemory(), schema)) {
            writer.rowWriter().writeRow(row -> {
                encoder.startRecord(row);
                assertThrows(SerdeException.class, () -> {
                    encoder.encodeObject(Argument.of(Object.class));
                    encoder.encodeInt(1);
                });
                encoder.startRecord(row);
                assertThrows(SerdeException.class, () -> {
                    encoder.encodeObject(Argument.of(Object.class));
                    encoder.encodeKey("m");
                    encoder.encodeObject(Argument.of(Map.class));
                    encoder.encodeKey("k1");
                    encoder.encodeKey("k2");
                });
                encoder.startRecord(row);
                assertThrows(SerdeException.class, () -> {
                    encoder.encodeObject(Argument.of(Object.class));
                    encoder.encodeKey("m");
                    encoder.encodeObject(Argument.of(Map.class));
                    encoder.encodeKey("k1");
                    encoder.finishStructure();
                });
            });
        }
    }

    @Test
    void aNullBeforeTheFirstKeyOfAStruct() throws IOException {
        FileSchema schema = FileSchema.builder("person")
            .struct("address", RepetitionType.OPTIONAL, a -> a.primitive("city", LogicalType.string(), RepetitionType.OPTIONAL))
            .build();
        ParquetEncoder encoder = new ParquetEncoder(schema, null);

        try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.inMemory(), schema)) {
            writer.rowWriter().writeRow(row -> {
                encoder.startRecord(row);
                SerdeException e = assertThrows(SerdeException.class, () -> {
                    encoder.encodeObject(Argument.of(Object.class));
                    encoder.encodeKey("address");
                    encoder.encodeObject(Argument.of(Object.class));
                    encoder.encodeNull();
                });
                assertEquals("No column key was written before the value", e.getMessage());
            });
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        nothing | A serializer did not write the record
        record  | A serializer did not finish the record
        column  | A serializer did not finish the column [stop.city]
        twice   | A serializer wrote a second object for a record
        key     | A serializer did not write a value for the column [stop]
        nested  | A serializer did not write a value for the column [stop.city]
        keys    | A serializer did not write a value for the column [stop.city]
        """)
    void aSerializerThatDoesNotWriteOneWholeObject(String output, String message) throws IOException {
        FileSchema schema = FileSchema.builder("route")
            .struct("stop", RepetitionType.OPTIONAL, s -> s
                .struct("city", RepetitionType.OPTIONAL, c -> c.primitive("name", LogicalType.string(), RepetitionType.OPTIONAL)))
            .build();
        try (ApplicationContext context = ApplicationContext.run(Map.of("test.route-serializer", true))) {
            SerdeException e = assertThrows(SerdeException.class, () ->
                ParquetFixture.encode(context, Route.class, schema, List.of(new Route(output))));

            assertEquals(message, e.getMessage());
        }
    }

    @Test
    void everyRecordHasAContextOfItsOwn() throws IOException {
        try (ApplicationContext context = ApplicationContext.run(settings(false, "test.date-serializer", true))) {
            FileSchema schema = FileSchema.builder("day").primitive("date", LogicalType.string(), REQUIRED).build();
            DaySerializer serializer = context.getBean(DaySerializer.class);

            ParquetFixture.encode(context, Day.class, schema, List.of(new Day(LocalDate.EPOCH), new Day(LocalDate.EPOCH)));

            assertEquals(2, serializer.contexts.size());
            assertNotSame(serializer.contexts.get(0), serializer.contexts.get(1));
        }
    }

    @Test
    void rejectedNestedRecordClearsTapeAndSubsequentRecordSucceeds() throws IOException {
        FileSchema schema = FileSchema.builder("trip")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .list("stops", REQUIRED, e -> e.struct(REQUIRED, s -> s
                .primitive("city", LogicalType.string(), REQUIRED)
                .primitive("arrival", LogicalType.date(), REQUIRED)))
            .build();
        try (ApplicationContext context = ApplicationContext.run();
             ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.inMemory(), schema)) {
            RecordEncoder<Trip> encoder = new RecordEncoder<>(ParquetFixture.registry(context), schema, Argument.of(Trip.class));
            assertThrows(IllegalArgumentException.class, () ->
                encoder.write(writer.rowWriter(), new Trip(1, List.of(new Stop(null, LocalDate.EPOCH)))));
            // Reuse the same encoder on a fresh file to verify that the tape is cleared after a rejection
            try (ParquetFileWriter nextWriter = ParquetFileWriter.create(OutputFile.inMemory(), schema)) {
                encoder.write(nextWriter.rowWriter(), new Trip(2, List.of(new Stop("Rome", LocalDate.EPOCH))));
            }
        }
    }

    private static void assertFails(String message, boolean runtimeSerializers, FileSchema schema) {
        SerdeException e = assertThrows(SerdeException.class, () ->
            encode(runtimeSerializers, Trip.class, schema, new Trip(1, List.of(new Stop("Rome", LocalDate.EPOCH)))));

        assertEquals(message, e.getMessage());
    }

    private static <T> void encode(boolean runtimeSerializers, Class<T> type, @Nullable FileSchema schema, T instance) throws IOException {
        try (ApplicationContext context = ApplicationContext.run(settings(runtimeSerializers, "test", true))) {
            ParquetFixture.encode(context, type, schema == null ? ParquetFixture.schema(context, type) : schema, List.of(instance));
        }
    }

    private static Class<?> serializer(boolean runtimeSerializers) throws IOException {
        Argument<Trip> type = Argument.of(Trip.class);
        try (ApplicationContext context = ApplicationContext.run(settings(runtimeSerializers, "test", true));
             Serializer.EncoderContext encoderContext = ParquetFixture.registry(context).newEncoderContext(null)) {
            return encoderContext.findSerializer(type).createSpecific(encoderContext, type).getClass();
        }
    }

    private static Class<?> deserializer(boolean runtimeDeserializers) throws IOException {
        Argument<Trip> type = Argument.of(Trip.class);
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.serde.deserialization.disable-generated-deserializer", runtimeDeserializers));
             Deserializer.DecoderContext decoderContext = ParquetFixture.registry(context).newDecoderContext(null)) {
            return decoderContext.findDeserializer(type).createSpecific(decoderContext, type).getClass();
        }
    }

    private static Map<String, Object> settings(boolean runtimeSerializers, String name, Object value) {
        return Map.of("micronaut.serde.serialization.disable-generated-serializer", runtimeSerializers, name, value);
    }

    @Serdeable
    @ParquetSchema
    record Trip(long id, List<Stop> stops) {
    }

    @Serdeable
    record Stop(String city, LocalDate arrival) {
    }

    @Serdeable
    @ParquetSchema
    record Price(@ParquetField(precision = 4, scale = 2) BigDecimal amount) {
    }

    @Serdeable
    @ParquetSchema
    record Game(Map<String, @Nullable Integer> scores) {
    }

    @Serdeable
    record Route(String output) {
    }

    @Serdeable
    record Day(LocalDate date) {
    }

    @Serdeable
    record Code(@JsonValue String value) {
    }

    @Singleton
    @Requires(property = "test.date-serializer")
    static class DaySerializer implements Serializer<LocalDate> {
        private final List<EncoderContext> contexts = new ArrayList<>();

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends LocalDate> type, LocalDate value) throws IOException {
            contexts.add(context);
            encoder.encodeString("day " + value.toEpochDay());
        }
    }

    /**
     * Writes less or more than one whole object.
     */
    @Singleton
    @Requires(property = "test.route-serializer")
    static class RouteSerializer implements Serializer<Route> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Route> type, Route value) throws IOException {
            switch (value.output()) {
                case "record" -> encoder.encodeObject(type);
                case "column" -> {
                    Encoder route = encoder.encodeObject(type);
                    route.encodeKey("stop");
                    Encoder stop = route.encodeObject(type);
                    stop.encodeKey("city");
                    Encoder city = stop.encodeObject(type);
                    city.encodeKey("name");
                    city.encodeString("Rome");
                }
                case "twice" -> {
                    encoder.encodeObject(type).finishStructure();
                    encoder.encodeObject(type).finishStructure();
                }
                case "key" -> {
                    Encoder route = encoder.encodeObject(type);
                    route.encodeKey("stop");
                    route.finishStructure();
                }
                case "nested", "keys" -> {
                    Encoder route = encoder.encodeObject(type);
                    route.encodeKey("stop");
                    Encoder stop = route.encodeObject(type);
                    stop.encodeKey("city");
                    if (value.output().equals("keys")) {
                        stop.encodeKey("city");
                        stop.encodeNull();
                    }
                    stop.finishStructure();
                    route.finishStructure();
                }
                default -> {
                    // Writes nothing
                }
            }
        }
    }
}
