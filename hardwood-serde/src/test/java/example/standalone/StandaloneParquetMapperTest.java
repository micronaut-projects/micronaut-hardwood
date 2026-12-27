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
package example.standalone;

import dev.hardwood.InputFile;
import dev.hardwood.MetadataSource;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.metadata.ParsedFooter;
import dev.hardwood.schema.FileSchema;
import example.guarded.model.Guarded;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.env.Environment;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetMapper.CloseableParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serde;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mapper without an application context, for types that are not in a package of Micronaut.
 */
class StandaloneParquetMapperTest {

    private static final List<Item> ITEMS = List.of(new Item(1, "a", List.of("x")), new Item(2, null, List.of()));

    @TempDir
    Path directory;

    @Test
    void theDefaultMapperIsShared() throws IOException {
        ParquetMapper mapper = ParquetMapper.getDefault();
        assertSame(mapper, ParquetMapper.getDefault());
        assertFalse(mapper instanceof AutoCloseable);
        assertEquals(ITEMS, roundTrip(mapper, Item.class, ITEMS));
        assertEquals(ITEMS, roundTrip(ParquetMapper.getDefault(), Item.class, ITEMS));
    }

    @Test
    void theDefaultMapperHasNoBeansOfTheApplication() throws IOException {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> roundTrip(ParquetMapper.getDefault(), Other.class, List.of(new Other(1))));
        assertTrue(e.getMessage().contains("There is no Parquet schema for [" + Other.class.getCanonicalName() + "]"), e.getMessage());

        // It makes no difference that the factory method returns the class itself
        assertThrows(IllegalArgumentException.class, () -> roundTrip(ParquetMapper.getDefault(), Made.class, List.of(new Made(1))));

        // A class that defines a schema is found like a generated one
        assertEquals(List.of(new Written(1)), roundTrip(ParquetMapper.getDefault(), Written.class, List.of(new Written(1))));

        Path path;
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of(), "example.standalone")) {
            path = write(mapper, "labelled", Labelled.class, List.of(new Labelled(new Label("a"))));
        }
        IntrospectionException noSerde = assertThrows(IntrospectionException.class, () -> read(ParquetMapper.getDefault(), path, Labelled.class));
        assertTrue(noSerde.getMessage().contains(Label.class.getSimpleName()), noSerde.getMessage());
    }

    @Test
    void aMapperCanHaveTheBeansOfAPackage() throws IOException {
        Beans.FOOTERS.clear();
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of("micronaut.hardwood.threads", 0), "example.standalone")) {
            assertNotSame(ParquetMapper.getDefault(), mapper);
            assertEquals(ITEMS, roundTrip(mapper, Item.class, ITEMS));
            // The schema and the source of the footers come from a factory, so their types are not in the package
            assertEquals(List.of(new Other(1)), roundTrip(mapper, Other.class, List.of(new Other(1))));
            assertEquals(2, Beans.FOOTERS.size());
            assertEquals(List.of(new Made(1)), roundTrip(mapper, Made.class, List.of(new Made(1))));
            assertEquals(List.of(new Labelled(new Label("a"))), roundTrip(mapper, Labelled.class, List.of(new Labelled(new Label("a")))));
        }
    }

    @Test
    void severalFilesAreReadAsOne() throws IOException {
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of())) {
            Path first = write(mapper, "first", Item.class, ITEMS);
            Path second = write(mapper, "second", Item.class, ITEMS);
            try (ParquetRecordReader<Item> reader = mapper.reader(InputFile.ofPaths(first, second), Item.class)) {
                assertEquals(4, reader.stream().count());
            }
        }
    }

    @Test
    void aPackageIsNotAPrefix() {
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of(), "example.stand")) {
            assertThrows(IllegalArgumentException.class, () -> roundTrip(mapper, Other.class, List.of(new Other(1))));
        }
    }

    @Test
    void theConfigurationIsTheOnlyOne() throws IOException {
        withProperty("micronaut.hardwood.threads", "-1", () -> {
            try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of())) {
                assertEquals(ITEMS, roundTrip(mapper, Item.class, ITEMS));
            }
        });
        Map<String, Object> invalid = Map.of("micronaut.hardwood.threads", -1);
        RuntimeException e = assertThrows(RuntimeException.class, () -> ParquetMapper.create(invalid));
        assertTrue(e.getMessage().contains("[micronaut.hardwood.threads] must be zero or greater, but was -1"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"configuration", "definitions", "resolution", "scopes"})
    void codeThatConfiguresEveryContextDoesNotApply(String change) throws IOException {
        withProperty(HostConfigurer.CHANGE, change, () -> {
            assertThrows(RuntimeException.class, () -> {
                try (ApplicationContext context = ApplicationContext.run()) {
                    context.getBean(ParquetMapper.class);
                }
            });
            try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of())) {
                assertEquals(ITEMS, roundTrip(mapper, Item.class, ITEMS));
            }
        });
    }

    @Test
    void noEnvironmentIsActive() throws IOException {
        withProperty(Environment.ENVIRONMENTS_PROPERTY, "standalone", () -> {
            List<InEnvironment> records = List.of(new InEnvironment(1));
            try (ApplicationContext context = ApplicationContext.run()) {
                assertEquals(records, roundTrip(context.getBean(ParquetMapper.class), InEnvironment.class, records));
            }
            try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of(), "example.standalone")) {
                assertThrows(IllegalArgumentException.class, () -> roundTrip(mapper, InEnvironment.class, records));
            }
        });
    }

    @Test
    void aDisabledPackageStaysDisabled() throws IOException {
        List<Guarded> records = List.of(new Guarded(1));
        assertThrows(IllegalArgumentException.class, () -> roundTrip(ParquetMapper.getDefault(), Guarded.class, records));
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of(), "example.guarded.model")) {
            assertThrows(IllegalArgumentException.class, () -> roundTrip(mapper, Guarded.class, records));
        }
        try (CloseableParquetMapper mapper = ParquetMapper.create(Map.of("example.guarded", true))) {
            assertEquals(records, roundTrip(mapper, Guarded.class, records));
        }
    }

    @Test
    void aClosedMapperOpensNoFiles() throws IOException {
        CloseableParquetMapper mapper = ParquetMapper.create(Map.of("micronaut.hardwood.threads", 1));
        Path path = write(mapper, "items", Item.class, ITEMS);
        mapper.close();
        mapper.close();
        assertThrows(RuntimeException.class, () -> read(mapper, path, Item.class));
        assertEquals(ITEMS, read(ParquetMapper.getDefault(), path, Item.class));
    }

    private static void withProperty(String name, String value, Action action) throws IOException {
        String previous = System.setProperty(name, value);
        try {
            action.run();
        } finally {
            if (previous == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, previous);
            }
        }
    }

    private <T> List<T> roundTrip(ParquetMapper mapper, Class<T> type, List<T> records) throws IOException {
        return read(mapper, write(mapper, type.getSimpleName(), type, records), type);
    }

    private <T> Path write(ParquetMapper mapper, String name, Class<T> type, List<T> records) throws IOException {
        Path path = directory.resolve(name + ".parquet");
        try (ParquetRecordWriter<T> writer = mapper.writer(path, type)) {
            writer.writeAll(records);
        }
        return path;
    }

    private static <T> List<T> read(ParquetMapper mapper, Path path, Class<T> type) throws IOException {
        try (ParquetRecordReader<T> reader = mapper.reader(path, type)) {
            return reader.stream().toList();
        }
    }

    @Serdeable
    @ParquetSchema
    record Item(long id, @org.jspecify.annotations.Nullable String name, List<String> tags) {
    }

    @Serdeable
    record Other(int id) {
    }

    @Serdeable
    record Written(int id) {
    }

    @Singleton
    static class WrittenSchema implements ParquetSchemaDefinition<Written> {

        @Override
        public Argument<Written> type() {
            return Argument.of(Written.class);
        }

        @Override
        public FileSchema schema() {
            return FileSchema.builder("written").primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED).build();
        }
    }

    @Serdeable
    record InEnvironment(int id) {
    }

    @Singleton
    @Requires(env = "standalone")
    static class InEnvironmentSchema implements ParquetSchemaDefinition<InEnvironment> {

        @Override
        public Argument<InEnvironment> type() {
            return Argument.of(InEnvironment.class);
        }

        @Override
        public FileSchema schema() {
            return FileSchema.builder("in_environment").primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED).build();
        }
    }

    @Serdeable
    record Made(int id) {
    }

    // Not a bean, but the type that a factory method returns
    static class MadeSchema implements ParquetSchemaDefinition<Made> {

        @Override
        public Argument<Made> type() {
            return Argument.of(Made.class);
        }

        @Override
        public FileSchema schema() {
            return FileSchema.builder("made").primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED).build();
        }
    }

    // Not serializable without a serde
    record Label(String text) {
    }

    @Serdeable
    record Labelled(Label label) {
    }

    @Singleton
    static class LabelSerde implements Serde<Label> {

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Label> type, Label value) throws IOException {
            encoder.encodeString(value.text());
        }

        @Override
        public Label deserialize(Decoder decoder, DecoderContext context, Argument<? super Label> type) throws IOException {
            return new Label(decoder.decodeString());
        }
    }

    @Factory
    static class Beans {

        static final List<String> FOOTERS = new ArrayList<>();

        @Singleton
        ParquetSchemaDefinition<Other> other() {
            return new Definition<>(Argument.of(Other.class),
                FileSchema.builder("other").primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED).build());
        }

        @Singleton
        ParquetSchemaDefinition<Labelled> labelled() {
            return new Definition<>(Argument.of(Labelled.class),
                FileSchema.builder("labelled").primitive("label", LogicalType.string(), RepetitionType.REQUIRED).build());
        }

        @Singleton
        MadeSchema made() {
            return new MadeSchema();
        }

        @Singleton
        MetadataSource footers() {
            return file -> {
                FOOTERS.add(file.name());
                return ParsedFooter.readFrom(file);
            };
        }
    }

    private record Definition<T>(Argument<T> type, FileSchema schema) implements ParquetSchemaDefinition<T> {
    }

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }
}
