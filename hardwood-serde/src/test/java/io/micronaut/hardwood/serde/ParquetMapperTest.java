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

import com.fasterxml.jackson.annotation.JsonIdentityInfo;
import com.fasterxml.jackson.annotation.ObjectIdGenerators;
import dev.hardwood.HardwoodContext;
import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.ColumnMetaData;
import dev.hardwood.metadata.CompressionCodec;
import dev.hardwood.metadata.Encoding;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.metadata.RowGroup;
import dev.hardwood.reader.FilterPredicate;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowGroupPredicate;
import dev.hardwood.reader.SchemaIncompatibleException;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ColumnEncoding;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.RowWriteResult;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Primary;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.exceptions.SerdeException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ParquetMapperTest {

    private static final List<Item> ITEMS = List.of(new Item(1, "one"), new Item(2, "two"), new Item(3, "three"));

    private ApplicationContext context;
    private ParquetMapper parquet;

    @BeforeAll
    void start() {
        context = ApplicationContext.run(Map.of("spec.name", "ParquetMapperTest"));
        parquet = context.getBean(ParquetMapper.class);
    }

    @AfterAll
    void stop() {
        context.close();
    }

    @Test
    void readsWhatItWrites(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("items.parquet");
        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(path), Item.class)) {
            writer.write(ITEMS.get(0));
            writer.writeAll(ITEMS.subList(1, 2));
            writer.writeAll(ITEMS.stream().skip(2));
        }

        try (ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(path), Item.class)) {
            assertEquals(ITEMS, list(reader));
            assertEquals(ITEMS, reader.stream().toList(), "Every iteration starts with the first record");
        }
    }

    @Test
    void theFileAppearsWhenTheWriterIsClosed(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("items.parquet");
        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(path), Item.class)) {
            writer.writeAll(ITEMS);
            assertFalse(Files.exists(path));
        }

        assertEquals(List.of(path), files(directory));
    }

    @Test
    void aRecordThatDoesNotFitLeavesNoFile(@TempDir Path directory) throws IOException {
        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(directory.resolve("items.parquet")), Item.class)) {
            writer.write(ITEMS.getFirst());
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> writer.write(new Item(2, null)));
            assertTrue(e.getMessage().contains("name"), e.getMessage());
            assertThrows(IllegalStateException.class, () -> writer.write(ITEMS.getFirst()));
        }

        assertEquals(List.of(), files(directory));
    }

    @Test
    void aRecordThatCannotBeSerializedLeavesNoFile(@TempDir Path directory) throws IOException {
        try (ParquetRecordWriter<Fragile> writer = parquet.writer(OutputFile.of(directory.resolve("fragile.parquet")), Fragile.class)) {
            writer.write(new Fragile("a"));
            // No column has rejected a value, so this is not a record to leave out
            assertThrows(SerdeException.class, () -> writer.tryWrite(new Fragile("broken")));
            assertThrows(IllegalStateException.class, () -> writer.write(new Fragile("b")));
        }

        assertEquals(List.of(), files(directory));
    }

    @Test
    void aFailureOfTheIterationLeavesTheOldFile(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("items.parquet");
        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(path), Item.class)) {
            writer.writeAll(ITEMS);
        }
        Stream<Item> failing = Stream.of(4, 5, 0).map(i -> new Item(20 / i, "new"));

        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(path), Item.class)) {
            assertThrows(ArithmeticException.class, () -> writer.writeAll(failing));
        }

        assertEquals(List.of(path), files(directory));
        try (ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(path), Item.class)) {
            assertEquals(ITEMS, list(reader));
        }
    }

    @Test
    void recordsThatCannotBeIteratedLeaveNoFile(@TempDir Path directory) throws IOException {
        Iterable<Item> failing = () -> {
            throw new IllegalStateException("No records");
        };

        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(directory.resolve("items.parquet")), Item.class)) {
            writer.write(ITEMS.getFirst());
            assertThrows(IllegalStateException.class, () -> writer.writeAll(failing));
        }

        assertEquals(List.of(), files(directory));
    }

    @Test
    void aStreamThatWasUsedLeavesNoFile(@TempDir Path directory) throws IOException {
        Stream<Item> used = ITEMS.stream();
        assertEquals(3, used.count());

        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(directory.resolve("items.parquet")), Item.class)) {
            writer.write(ITEMS.getFirst());
            assertThrows(IllegalStateException.class, () -> writer.writeAll(used));
        }

        assertEquals(List.of(), files(directory));
    }

    @Test
    void aClosedWriterTakesNoRecords() throws IOException {
        ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.inMemory(), Item.class);
        writer.close();
        Iterator<Item> records = ITEMS.iterator();

        assertThrows(IllegalStateException.class, () -> writer.writeAll(List.of()));
        assertThrows(IllegalStateException.class, () -> writer.writeAll(Stream.empty()));
        assertThrows(IllegalStateException.class, () -> writer.writeAll(() -> records));
        assertEquals(ITEMS.getFirst(), records.next());
    }

    @Test
    void theCallerCanDiscardAFile(@TempDir Path directory) throws IOException {
        try (ParquetRecordWriter<Item> writer = parquet.writer(OutputFile.of(directory.resolve("items.parquet")), Item.class)) {
            writer.writeAll(ITEMS);
            writer.abort();
        }

        assertEquals(List.of(), files(directory));
    }

    @Test
    void aRecordThatDoesNotFitCanBeLeftOut() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Item> writer = parquet.writer(file, Item.class)) {
            assertInstanceOf(RowWriteResult.Staged.class, writer.tryWrite(ITEMS.get(0)));
            RowWriteResult.Rejected rejected = assertInstanceOf(RowWriteResult.Rejected.class, writer.tryWrite(new Item(9, null)));
            assertEquals("name", rejected.fieldPath());
            assertInstanceOf(RowWriteResult.Staged.class, writer.tryWrite(ITEMS.get(1)));
        }

        assertEquals(ITEMS.subList(0, 2), read(file.buffer(), Item.class));
    }

    @Test
    void anObjectIsWrittenInFullInEveryRecord() throws IOException {
        Owner owner = new Owner(1, "Ada");
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Pet> writer = parquet.writer(file, Pet.class)) {
            writer.write(new Pet("a", owner));
            // The owner was seen in a record that is not in the file
            assertInstanceOf(RowWriteResult.Rejected.class, writer.tryWrite(new Pet(null, owner)));
            writer.write(new Pet("b", owner));
        }

        assertEquals(List.of(new Pet("a", owner), new Pet("b", owner)), read(file.buffer(), Pet.class));
    }

    @Test
    void theConfigurationApplies() throws IOException {
        try (ApplicationContext configured = ApplicationContext.run(Map.of(
            "micronaut.hardwood.threads", 0,
            "micronaut.hardwood.writer.compression", "gzip",
            "micronaut.hardwood.writer.compression-level", 9,
            "micronaut.hardwood.writer.row-group-target-rows", 2,
            "micronaut.hardwood.writer.precision-loss-policy", "round"
        ))) {
            ParquetMapper mapper = configured.getBean(ParquetMapper.class);
            InMemoryOutputFile file = OutputFile.inMemory();
            try (ParquetRecordWriter<Price> writer = mapper.writer(file, Price.class)) {
                writer.writeAll(Stream.of("1.111", "2.226", "3").map(amount -> new Price(new BigDecimal(amount))));
            }

            try (ParquetRecordReader<Price> reader = mapper.reader(InputFile.of(file.buffer()), Price.class)) {
                assertEquals(List.of("1.11", "2.23", "3.00"), reader.stream().map(price -> price.amount().toPlainString()).toList());
            }
            List<RowGroup> rowGroups = rowGroups(file.buffer());
            assertEquals(List.of(2L, 1L), rowGroups.stream().map(RowGroup::numRows).toList());
            assertEquals(CompressionCodec.GZIP, rowGroups.getFirst().columns().getFirst().metaData().codec());
        }
    }

    @Test
    void columnsAreStoredAsTheTypeSays() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Event> writer = parquet.writer(file, Event.class)) {
            writer.writeAll(IntStream.range(0, 1000).mapToObj(i -> new Event(i, i)));
        }

        List<ColumnMetaData> columns = rowGroups(file.buffer()).getFirst().columns().stream().map(column -> column.metaData()).toList();
        assertTrue(columns.get(0).encodings().contains(Encoding.DELTA_BINARY_PACKED), columns.get(0).encodings()::toString);
        assertNotNull(columns.get(0).bloomFilterOffset());
        assertFalse(columns.get(1).encodings().contains(Encoding.DELTA_BINARY_PACKED));
        assertNull(columns.get(1).bloomFilterOffset());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void theSchemaIsTheOneOfTheTypeArguments(@TempDir Path directory) throws IOException {
        Argument<Box<String>> text = Argument.of((Class) Box.class, String.class);
        Argument<Box<Long>> number = Argument.of((Class) Box.class, Long.class);
        Argument<Box<Integer>> other = Argument.of((Class) Box.class, Integer.class);

        assertEquals("text", writeOne(directory.resolve("text.parquet"), text, new Box<>("a")));
        assertEquals("number", writeOne(directory.resolve("number.parquet"), number, new Box<>(1L)));
        // This one names the type parameter after the type and not T
        assertEquals("text", writeOne(directory.resolve("named.parquet"), (Argument) Argument.of(Box.class, Argument.STRING), new Box<>("a")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), other));
        assertEquals("There is no Parquet schema for [" + Box.class.getCanonicalName() + "<java.lang.Integer>]. Declare a bean of the type ParquetSchemaDefinition<Box<Integer>>",
            e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Unknown.class));
        assertEquals("There is no Parquet schema for [" + Unknown.class.getCanonicalName() + "]. Declare a bean of the type ParquetSchemaDefinition<Unknown>", e.getMessage());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aSchemaWithoutATypeArgumentIsUsedForThoseThatItIncludes(@TempDir Path directory) throws IOException {
        assertEquals("any", writeOne(directory.resolve("any.parquet"), (Argument) Argument.of(AnyCounter.class, Long.class), new AnyCounter<>(1)));
        assertEquals("text", writeOne(directory.resolve("anyText.parquet"), (Argument) Argument.of(AnyCounter.class, String.class), new AnyCounter<>(1)));
        assertEquals("any", writeOne(directory.resolve("anyRaw.parquet"), (Argument) Argument.of(AnyCounter.class), new AnyCounter<>(1)));
        assertEquals("raw", writeOne(directory.resolve("raw.parquet"), (Argument) Argument.of(RawCounter.class), new RawCounter<>(1)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(RawCounter.class, Long.class)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(NumberCounter.class, Long.class)));
        assertEquals("bounded", writeOne(directory.resolve("bounded.parquet"), (Argument) Argument.of(BoundedCounter.class, Long.class), new BoundedCounter<>(1)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(ObjectCounter.class, String.class)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(VariableCounter.class, String.class)));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aTypeVariableWithABoundIsNotTheSameAsItsBound(@TempDir Path directory) throws IOException {
        assertEquals("exact", writeOne(directory.resolve("exact.parquet"), (Argument) Argument.of(VariableCounter.class, Number.class), new VariableCounter<>(1)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(VariableCounter.class, Long.class)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(Pair.class, String.class, Long.class)));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aWildcardIsNotTheSameAsItsBound(@TempDir Path directory) throws IOException {
        Argument<?>[] number = {Argument.of(Number.class)};
        Argument<?> extendsNumber = Argument.ofWildcard(Number.class, "T", null, null, number, null);
        Argument<?> superNumber = Argument.ofWildcard(Number.class, "T", null, null, null, number);

        assertEquals("number", writeOne(directory.resolve("number.parquet"), (Argument) Argument.of(NumberCounter.class, Number.class), new NumberCounter<>(1)));
        assertEquals("numbers", writeOne(directory.resolve("numbers.parquet"), (Argument) Argument.of(NumberCounter.class, extendsNumber), new NumberCounter<>(1)));
        assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Argument.of(NumberCounter.class, superNumber)));
    }

    private <T> String writeOne(Path path, Argument<T> type, T value) throws IOException {
        return writeOne(parquet, path, type, value);
    }

    private static <T> String writeOne(ParquetMapper mapper, Path path, Argument<T> type, T value) throws IOException {
        try (ParquetRecordWriter<T> writer = mapper.writer(OutputFile.of(path), type)) {
            writer.write(value);
        }
        try (ParquetRecordReader<T> reader = mapper.reader(InputFile.of(path), type)) {
            assertEquals(List.of(value), reader.stream().toList());
        }
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path))) {
            return reader.getFileSchema().getName();
        }
    }

    @Test
    void aTypeWithoutASchemaCanOnlyBeRead() throws IOException {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parquet.writer(OutputFile.inMemory(), Plain.class));
        assertEquals("There is no Parquet schema for [io.micronaut.hardwood.serde.ParquetMapperTest.Plain]. Annotate the type with @ParquetSchema and add"
            + " micronaut-hardwood-processor to the annotation processors, or declare a bean of the type ParquetSchemaDefinition<Plain>", e.getMessage());

        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Item> writer = parquet.writer(file, Item.class)) {
            writer.writeAll(ITEMS);
        }
        assertEquals(List.of(new Plain("one"), new Plain("two"), new Plain("three")), read(file.buffer(), Plain.class));
    }

    @Test
    void theSchemaOfASubclassIsNotTheOneOfItsParent() throws IOException {
        assertEquals("parent", schemaOf(new Parent(1)));
        assertEquals("child", schemaOf(new Child(1, 2)));
    }

    @Test
    void aBeanSuppliesTheSchemaOfATypeWithoutTheAnnotation() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Foreign> writer = parquet.writer(file, Foreign.class)) {
            writer.write(new Foreign("a"));
        }

        assertEquals(List.of(new Foreign("a")), read(file.buffer(), Foreign.class));
    }

    @Test
    void aFileThatCannotBeReadAsTheTypeIsClosed() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Price> writer = parquet.writer(file, Price.class)) {
            writer.write(new Price(BigDecimal.ONE));
        }
        Closeable input = new Closeable(InputFile.of(file.buffer()));

        SerdeException e = assertThrows(SerdeException.class, () -> parquet.reader(input, Item.class));
        assertTrue(e.getMessage().startsWith("The file has no column ["), e.getMessage());
        assertTrue(input.closed);
    }

    @Test
    void anIterationEnds() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Item> writer = parquet.writer(file, Item.class)) {
            writer.writeAll(ITEMS);
        }
        ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(file.buffer()), Item.class);
        Iterator<Item> complete = reader.iterator();
        for (Item item : ITEMS) {
            assertEquals(item, complete.next());
        }
        assertFalse(complete.hasNext());
        assertFalse(complete.hasNext());
        assertThrows(NoSuchElementException.class, complete::next);

        Iterator<Item> open = reader.iterator();
        assertEquals(ITEMS.getFirst(), open.next());
        reader.close();
        assertThrows(IllegalStateException.class, open::hasNext);
        assertThrows(IllegalStateException.class, open::next);
        assertThrows(IllegalStateException.class, reader::iterator);
    }

    @Test
    void aStreamKeepsTheOrderAndClosesItsRows() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        List<Item> items = IntStream.range(0, 5000).mapToObj(i -> new Item(i, "item " + i)).toList();
        try (ParquetRecordWriter<Item> writer = parquet.writer(file, Item.class)) {
            writer.writeAll(items);
        }
        try (ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(file.buffer()), Item.class)) {
            Stream<Item> stream = reader.stream();
            Iterator<Item> records = stream.iterator();
            assertEquals(items.getFirst(), records.next());
            stream.close();
            assertFalse(records.hasNext());

            assertEquals(items, reader.stream().parallel().toList());
            assertEquals(items.subList(0, 3000), reader.stream().parallel().limit(3000).toList());
            assertTrue(reader.spliterator().hasCharacteristics(Spliterator.ORDERED));
        }
    }

    @Test
    void aRecordThatCannotBeRead() throws IOException {
        FileSchema schema = FileSchema.builder("x").primitive("name", LogicalType.string(), RepetitionType.OPTIONAL).build();
        ByteBuffer file = ParquetFixture.byHand(schema, List.of("a", "", "b"), (row, name) -> {
            if (!name.isEmpty()) {
                row.setString("name", name);
            }
        });
        try (ParquetRecordReader<Plain> reader = parquet.reader(InputFile.of(file), Plain.class)) {
            Iterator<Plain> records = reader.iterator();
            assertEquals(new Plain("a"), records.next());
            assertInstanceOf(SerdeException.class, assertThrows(UncheckedIOException.class, records::next).getCause());
            assertEquals(new Plain("b"), records.next());
            assertFalse(records.hasNext());
        }
    }

    @Test
    void pathOverloadsAndOptionsWork(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("items.parquet");
        ParquetWriteOptions writeOptions = ParquetWriteOptions.builder()
            .writerConfig(builder -> builder.compression(Compression.gzip()))
            .metadata("owner", "micronaut")
            .build();
        try (ParquetRecordWriter<Item> writer = parquet.writer(path, Item.class, writeOptions)) {
            writer.writeAll(ITEMS.stream());
        }

        try (ParquetRecordReader<Item> reader = parquet.reader(path, Item.class)) {
            assertEquals(ITEMS, reader.stream().toList());
            assertEquals("micronaut", reader.metadata().keyValueMetadata().get("owner"));
            assertEquals(CompressionCodec.GZIP, reader.metadata().rowGroups().getFirst().columns().getFirst().metaData().codec());
            assertEquals(1, reader.fileCount());
        }

        ParquetReadOptions filtered = ParquetReadOptions.builder()
            .filter(FilterPredicate.gt("id", 1))
            .build();
        try (ParquetRecordReader<Item> reader = parquet.reader(path, Item.class, filtered)) {
            assertEquals(ITEMS.subList(1, 3), reader.stream().toList());
        }

        // Filter on a column NOT in the projected DTO (Plain only reads "name")
        try (ParquetRecordReader<Plain> reader = parquet.reader(path, Plain.class, filtered)) {
            assertEquals(List.of(new Plain("two"), new Plain("three")), reader.stream().toList());
        }

        ParquetReadOptions paged = ParquetReadOptions.builder().skip(1).limit(1).build();
        try (ParquetRecordReader<Item> reader = parquet.reader(path, Item.class, paged)) {
            assertEquals(List.of(ITEMS.get(1)), reader.stream().toList());
        }
    }

    @Test
    void theLastRecordsOfAFile() throws IOException {
        ByteBuffer file = write(Item.class, ITEMS);
        ParquetReadOptions lastTwo = ParquetReadOptions.builder().tail(2).build();
        try (ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(file), Item.class, lastTwo)) {
            assertEquals(ITEMS.subList(1, 3), list(reader));
        }
        for (ParquetReadOptions.Builder options : List.of(
            ParquetReadOptions.builder().filter(FilterPredicate.gt("id", 1)),
            ParquetReadOptions.builder().rowGroupFilter(RowGroupPredicate.byteRange(0, 1)),
            ParquetReadOptions.builder().skip(1),
            ParquetReadOptions.builder().limit(1))) {
            options.tail(1);
            assertEquals("tail cannot be combined with a filter, skip or limit",
                assertThrows(IllegalArgumentException.class, options::build).getMessage());
        }
        ParquetReadOptions.Builder none = ParquetReadOptions.builder();
        assertThrows(IllegalArgumentException.class, () -> none.tail(0));
    }

    @Test
    void severalFilesAreReadAsOne() throws IOException {
        List<InputFile> files = List.of(
            InputFile.of(write(Item.class, ITEMS.subList(0, 2))),
            InputFile.of(write(Item.class, List.of())),
            InputFile.of(write(Item.class, ITEMS.subList(2, 3))));
        try (ParquetRecordReader<Item> reader = parquet.reader(files, Item.class)) {
            assertEquals(ITEMS, list(reader));
            assertEquals(ITEMS, reader.stream().toList());
            assertEquals(3, reader.fileCount());
            assertEquals(2, reader.metadata().numRows());
            assertEquals(1, reader.metadata(2).numRows());
            assertThrows(IndexOutOfBoundsException.class, () -> reader.metadata(3));
        }

        ParquetReadOptions paged = ParquetReadOptions.builder().filter(FilterPredicate.notEq("id", 2)).skip(1).limit(5).build();
        try (ParquetRecordReader<Item> reader = parquet.reader(files, Item.class, paged)) {
            assertEquals(ITEMS.subList(2, 3), list(reader));
        }
        try (ParquetRecordReader<Item> reader = parquet.reader(files, Argument.of(Item.class))) {
            assertEquals(ITEMS, list(reader));
        }
        assertThrows(IllegalArgumentException.class, () -> parquet.reader(List.of(), Item.class));
    }

    @Test
    void optionsForASingleFileAreRefusedForSeveral() throws IOException {
        for (ParquetReadOptions options : List.of(
            ParquetReadOptions.builder().tail(1).build(),
            ParquetReadOptions.builder().rowGroupFilter(RowGroupPredicate.byteRange(0, 100)).build())) {
            List<Closeable> files = List.of(
                new Closeable(InputFile.of(write(Item.class, ITEMS))),
                new Closeable(InputFile.of(write(Item.class, ITEMS))));
            assertEquals("A row group filter and tail are for a single file, but there are 2",
                assertThrows(IllegalArgumentException.class, () -> parquet.reader(files, Item.class, options)).getMessage());
            assertTrue(files.stream().allMatch(file -> file.closed));
            parquet.reader(files.subList(0, 1), Item.class, options).close();
        }
    }

    @Test
    void theFilesCanHaveTheirColumnsInAnotherOrder() throws IOException {
        FileSchema first = FileSchema.builder("first")
            .struct("place", RepetitionType.REQUIRED, place -> place
                .primitive("city", LogicalType.string(), RepetitionType.REQUIRED)
                .primitive("zip", LogicalType.string(), RepetitionType.REQUIRED))
            .primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED)
            .build();
        FileSchema second = FileSchema.builder("second")
            .primitive("other", LogicalType.string(), RepetitionType.REQUIRED)
            .primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED)
            .struct("place", RepetitionType.REQUIRED, place -> place
                .primitive("zip", LogicalType.string(), RepetitionType.REQUIRED)
                .primitive("city", LogicalType.string(), RepetitionType.REQUIRED))
            .build();
        List<InputFile> files = List.of(
            InputFile.of(ParquetFixture.byHand(first, List.of(1), (row, id) -> row.setInt("id", id)
                .setStruct("place", place -> place.setString("city", "Oslo").setString("zip", "0150")))),
            InputFile.of(ParquetFixture.byHand(second, List.of(2), (row, id) -> row.setInt("id", id).setString("other", "x")
                .setStruct("place", place -> place.setString("city", "Berlin").setString("zip", "10115")))));
        try (ParquetRecordReader<Visit> reader = parquet.reader(files, Visit.class)) {
            assertEquals(List.of(new Visit(1, new Place("Oslo", "0150")), new Visit(2, new Place("Berlin", "10115"))), list(reader));
        }
    }

    @Test
    void aFileWithoutAColumnOfTheFirstIsRefused() throws IOException {
        List<Closeable> files = List.of(
            new Closeable(InputFile.of(write(Item.class, ITEMS))),
            new Closeable(InputFile.of(write(Price.class, List.of(new Price(BigDecimal.ONE))))));
        ParquetRecordReader<Item> reader = parquet.reader(files, Item.class);
        Iterator<Item> records = reader.iterator();
        for (Item item : ITEMS) {
            assertEquals(item, records.next());
        }
        assertThrows(SchemaIncompatibleException.class, records::next);
        reader.close();
        assertTrue(files.stream().allMatch(file -> file.closed));
    }

    @Test
    void aLimitOfZeroReadsNoRecords() throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Item> writer = parquet.writer(file, Item.class)) {
            writer.writeAll(ITEMS);
        }
        ParquetReadOptions none = ParquetReadOptions.builder().skip(1).limit(0).build();

        ParquetRecordReader<Item> reader = parquet.reader(InputFile.of(file.buffer()), Item.class, none);
        try (reader; Stream<Item> records = reader.stream()) {
            assertEquals(List.of(), records.toList());
            assertFalse(reader.iterator().hasNext());
        }
        assertThrows(IllegalStateException.class, reader::iterator);

        ParquetReadOptions unknownColumn = ParquetReadOptions.builder().filter(FilterPredicate.eq("unknown", 1)).limit(0).build();
        try (ParquetRecordReader<Item> filtered = parquet.reader(InputFile.of(file.buffer()), Item.class, unknownColumn)) {
            assertThrows(IllegalArgumentException.class, filtered::iterator);
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void schemasThatAreRegisteredAreFoundByTheirTypeArguments(@TempDir Path directory) throws IOException {
        FileSchema text = FileSchema.builder("text").primitive("value", LogicalType.string(), RepetitionType.REQUIRED).build();
        FileSchema number = FileSchema.builder("number").primitive("value", PhysicalType.INT64, RepetitionType.REQUIRED).build();
        try (ApplicationContext local = ApplicationContext.run()) {
            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(Unknown.class, String.class), text));
            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(Unknown.class, Long.class), number));
            ParquetMapper mapper = local.getBean(ParquetMapper.class);

            assertEquals("text", writeOne(mapper, directory.resolve("text.parquet"), (Argument) Argument.of(Unknown.class, String.class), new Unknown<>("a")));
            assertEquals("number", writeOne(mapper, directory.resolve("number.parquet"), (Argument) Argument.of(Unknown.class, Long.class), new Unknown<>(1L)));
            Argument<?> other = Argument.of(Unknown.class, Integer.class);
            assertThrows(IllegalArgumentException.class, () -> mapper.writer(OutputFile.inMemory(), other));

            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(Unknown.class), FileSchema.builder("raw")
                .primitive("value", LogicalType.string(), RepetitionType.REQUIRED).build()));
            assertEquals("raw", writeOne(mapper, directory.resolve("raw.parquet"), (Argument) Argument.of(Unknown.class), new Unknown<>("a")));
            assertThrows(IllegalArgumentException.class, () -> mapper.writer(OutputFile.inMemory(), other));
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aSchemaForTheExactTypeComesFirst(@TempDir Path directory) throws IOException {
        FileSchema registered = counter("registered");
        try (ApplicationContext local = ApplicationContext.run(Map.of("spec.name", "ParquetMapperTest"))) {
            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(AnyCounter.class, Long.class), registered));
            for (int i = 0; i < 2; i++) {
                local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(AnyCounter.class, Short.class), registered));
            }
            ParquetMapper mapper = local.getBean(ParquetMapper.class);

            assertEquals("registered", writeOne(mapper, directory.resolve("exact.parquet"), (Argument) Argument.of(AnyCounter.class, Long.class), new AnyCounter<>(1)));
            assertEquals("any", writeOne(mapper, directory.resolve("any.parquet"), (Argument) Argument.of(AnyCounter.class, Integer.class), new AnyCounter<>(1)));
            Argument<?> several = Argument.of(AnyCounter.class, Short.class);
            assertEquals("There is more than one Parquet schema for [" + AnyCounter.class.getCanonicalName() + "<java.lang.Short>]",
                assertThrows(IllegalArgumentException.class, () -> mapper.writer(OutputFile.inMemory(), several)).getMessage());
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aSchemaThatIsRegisteredLaterIsUsedForTheNextFile(@TempDir Path directory) throws IOException {
        Argument type = Argument.of(AnyCounter.class, Long.class);
        try (ApplicationContext local = ApplicationContext.run(Map.of("spec.name", "ParquetMapperTest"))) {
            ParquetMapper mapper = local.getBean(ParquetMapper.class);
            assertEquals("any", writeOne(mapper, directory.resolve("before.parquet"), type, new AnyCounter<>(1)));

            local.registerSingleton(ParquetSchemaDefinition.class, definition(type, counter("registered")));

            assertEquals("registered", writeOne(mapper, directory.resolve("after.parquet"), type, new AnyCounter<>(1)));
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aTypeWithoutTypeArgumentsUsesTheSchemaForAnyBeforeTheOneOfSome(@TempDir Path directory) throws IOException {
        Argument type = Argument.of(OneCounter.class);
        try (ApplicationContext local = ApplicationContext.run(Map.of("spec.name", "ParquetMapperTest"))) {
            ParquetMapper mapper = local.getBean(ParquetMapper.class);
            assertEquals("one", writeOne(mapper, directory.resolve("one.parquet"), type, new OneCounter<>(1)));

            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(OneCounter.class, Long.class), counter("other")));
            assertEquals("There is more than one Parquet schema for [" + OneCounter.class.getCanonicalName() + "]",
                assertThrows(IllegalArgumentException.class, () -> mapper.writer(OutputFile.inMemory(), type)).getMessage());

            Argument<?> any = Argument.ofWildcard(Object.class, "T", null, null, new Argument<?>[] {Argument.OBJECT_ARGUMENT}, null);
            local.registerSingleton(ParquetSchemaDefinition.class, definition(Argument.of(OneCounter.class, any), counter("any")));
            assertEquals("any", writeOne(mapper, directory.resolve("any.parquet"), type, new OneCounter<>(1)));
        }
    }

    @Test
    void thePrimarySchemaIsUsedIfThereAreSeveral(@TempDir Path directory) throws IOException {
        try (ApplicationContext local = ApplicationContext.run(Map.of("spec.name", "ParquetMapperTest.primary"))) {
            ParquetMapper mapper = local.getBean(ParquetMapper.class);
            assertEquals("primary", writeOne(mapper, directory.resolve("primary.parquet"), Argument.of(TwiceCounter.class), new TwiceCounter(1)));
        }
    }

    private static FileSchema counter(String name) {
        return FileSchema.builder(name).primitive("count", PhysicalType.INT32, RepetitionType.REQUIRED).build();
    }

    private static <T> ParquetSchemaDefinition<T> definition(Argument<T> type, FileSchema schema) {
        return new ParquetSchemaDefinition<>() {
            @Override
            public Argument<T> type() {
                return type;
            }

            @Override
            public FileSchema schema() {
                return schema;
            }
        };
    }

    @Test
    void explicitSchemaAndProgrammaticSingletonWork() throws IOException {
        FileSchema custom = FileSchema.builder("custom")
            .primitive("name", LogicalType.string(), RepetitionType.REQUIRED)
            .build();
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<Plain> writer = parquet.writer(file, Plain.class, ParquetWriteOptions.builder().schema(custom).build())) {
            writer.write(new Plain("hello"));
        }
        assertEquals(List.of(new Plain("hello")), read(file.buffer(), Plain.class));

        ParquetSchemaDefinition<Plain> programmatic = new ParquetSchemaDefinition<>() {
            @Override
            public Argument<Plain> type() {
                return Argument.of(Plain.class);
            }

            @Override
            public FileSchema schema() {
                return custom;
            }
        };
        try (ApplicationContext local = ApplicationContext.builder().start()) {
            local.registerSingleton(ParquetSchemaDefinition.class, programmatic);
            ParquetMapper mapper = local.getBean(ParquetMapper.class);
            InMemoryOutputFile out = OutputFile.inMemory();
            try (ParquetRecordWriter<Plain> writer = mapper.writer(out, Plain.class)) {
                writer.write(new Plain("world"));
            }
            try (ParquetRecordReader<Plain> reader = mapper.reader(InputFile.of(out.buffer()), Plain.class)) {
                assertEquals(List.of(new Plain("world")), reader.stream().toList());
            }
        }
    }

    @Test
    void allFilesShareOneContextThatClosesWithTheApplication() {
        ApplicationContext application = ApplicationContext.run();
        HardwoodContext hardwood = application.getBean(HardwoodContext.class);
        assertSame(hardwood, application.getBean(HardwoodContext.class));
        ParquetMapper mapper = application.getBean(ParquetMapper.class);
        application.close();

        assertThrows(IllegalStateException.class, () -> {
            try (ParquetRecordWriter<Item> writer = mapper.writer(OutputFile.inMemory(), Item.class)) {
                writer.writeAll(ITEMS);
            }
        });
    }

    private <T> String schemaOf(T instance) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        @SuppressWarnings("unchecked") Class<T> type = (Class<T>) instance.getClass();
        try (ParquetRecordWriter<T> writer = parquet.writer(file, type)) {
            writer.write(instance);
        }
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file.buffer()))) {
            return reader.getFileSchema().getName();
        }
    }

    private <T> ByteBuffer write(Class<T> type, List<T> records) throws IOException {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetRecordWriter<T> writer = parquet.writer(file, type)) {
            writer.writeAll(records);
        }
        return file.buffer();
    }

    private <T> List<T> read(ByteBuffer file, Class<T> type) throws IOException {
        try (ParquetRecordReader<T> reader = parquet.reader(InputFile.of(file), type)) {
            return list(reader);
        }
    }

    private static <T> List<T> list(Iterable<T> records) {
        List<T> list = new ArrayList<>();
        records.forEach(list::add);
        return list;
    }

    private static List<RowGroup> rowGroups(ByteBuffer file) throws IOException {
        try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(file))) {
            return reader.getFileMetaData().rowGroups();
        }
    }

    private static List<Path> files(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.toList();
        }
    }

    @Serdeable
    record Box<T>(T value) {
    }

    @Serdeable
    record Unknown<T>(T value) {
    }

    @Serdeable
    record Pair<A, B>(int count) {
    }

    @Serdeable
    record AnyCounter<T>(int count) {
    }

    @Serdeable
    record RawCounter<T>(int count) {
    }

    @Serdeable
    record BoundedCounter<T extends Number>(int count) {
    }

    @Serdeable
    record VariableCounter<T>(int count) {
    }

    @Serdeable
    record NumberCounter<T>(int count) {
    }

    @Serdeable
    record ObjectCounter<T>(int count) {
    }

    @Serdeable
    record OneCounter<T>(int count) {
    }

    @Serdeable
    record TwiceCounter(int count) {
    }

    @Singleton
    @Requires(property = "spec.name", value = "ParquetMapperTest")
    static class VariableSchema<T extends Number> implements ParquetSchemaDefinition<VariableCounter<T>> {

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Argument<VariableCounter<T>> type() {
            return (Argument) Argument.of(VariableCounter.class);
        }

        @Override
        public FileSchema schema() {
            return counter("variable");
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "ParquetMapperTest")
    static class PairSchema<T> implements ParquetSchemaDefinition<Pair<T, T>> {

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Argument<Pair<T, T>> type() {
            return (Argument) Argument.of(Pair.class);
        }

        @Override
        public FileSchema schema() {
            return counter("pair");
        }
    }

    @Factory
    @Requires(property = "spec.name", value = "ParquetMapperTest.primary")
    static class TwoSchemas {

        @Singleton
        ParquetSchemaDefinition<TwiceCounter> twice() {
            return definition(Argument.of(TwiceCounter.class), counter("twice"));
        }

        @Singleton
        @Primary
        ParquetSchemaDefinition<TwiceCounter> twicePrimary() {
            return definition(Argument.of(TwiceCounter.class), counter("primary"));
        }
    }

    @Factory
    @Requires(property = "spec.name", value = "ParquetMapperTest")
    static class GenericSchemas {

        @Singleton
        ParquetSchemaDefinition<Box<String>> text() {
            return definition(Box.class, FileSchema.builder("text").primitive("value", LogicalType.string(), RepetitionType.REQUIRED).build());
        }

        @Singleton
        ParquetSchemaDefinition<Box<Long>> number() {
            return definition(Box.class, FileSchema.builder("number").primitive("value", PhysicalType.INT64, RepetitionType.REQUIRED).build());
        }

        @Singleton
        ParquetSchemaDefinition<AnyCounter<String>> anyText() {
            return definition(AnyCounter.class, counter("text"));
        }

        @Singleton
        ParquetSchemaDefinition<AnyCounter<?>> any() {
            return definition(AnyCounter.class, counter("any"));
        }

        @Singleton
        @SuppressWarnings("rawtypes")
        ParquetSchemaDefinition<RawCounter> raw() {
            return definition(RawCounter.class, counter("raw"));
        }

        @Singleton
        ParquetSchemaDefinition<NumberCounter<? extends Number>> numbers() {
            return definition(NumberCounter.class, counter("numbers"));
        }

        @Singleton
        ParquetSchemaDefinition<BoundedCounter<?>> bounded() {
            return definition(BoundedCounter.class, counter("bounded"));
        }

        @Singleton
        ParquetSchemaDefinition<VariableCounter<Number>> exactlyNumberVariable() {
            return definition(VariableCounter.class, counter("exact"));
        }

        @Singleton
        ParquetSchemaDefinition<NumberCounter<Number>> exactlyNumber() {
            return definition(NumberCounter.class, counter("number"));
        }

        @Singleton
        ParquetSchemaDefinition<OneCounter<String>> one() {
            return definition(OneCounter.class, counter("one"));
        }

        @Singleton
        ParquetSchemaDefinition<ObjectCounter<Object>> objects() {
            return definition(ObjectCounter.class, counter("objects"));
        }

        @SuppressWarnings("unchecked")
        private static <T> ParquetSchemaDefinition<T> definition(Class<?> type, FileSchema schema) {
            return new ParquetSchemaDefinition<>() {
                @Override
                public Argument<T> type() {
                    return (Argument<T>) Argument.of(type);
                }

                @Override
                public FileSchema schema() {
                    return schema;
                }
            };
        }
    }

    /**
     * The processor does not generate a schema for a type with references.
     */
    @Singleton
    @Requires(property = "spec.name", value = "ParquetMapperTest")
    static class PetSchema implements ParquetSchemaDefinition<Pet> {

        @Override
        public Argument<Pet> type() {
            return Argument.of(Pet.class);
        }

        @Override
        public FileSchema schema() {
            return FileSchema.builder("pet")
                .primitive("name", LogicalType.string(), RepetitionType.REQUIRED)
                .struct("owner", RepetitionType.REQUIRED, owner -> owner
                    .primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED)
                    .primitive("name", LogicalType.string(), RepetitionType.OPTIONAL))
                .build();
        }
    }

    /**
     * Knows whether it was closed.
     */
    private static final class Closeable implements InputFile {
        private final InputFile file;
        private boolean closed;

        private Closeable(InputFile file) {
            this.file = file;
        }

        @Override
        public void open() throws IOException {
            file.open();
        }

        @Override
        public ByteBuffer readRange(long offset, int length) throws IOException {
            return file.readRange(offset, length);
        }

        @Override
        public long length() throws IOException {
            return file.length();
        }

        @Override
        public String name() {
            return file.name();
        }

        @Override
        public void close() throws IOException {
            closed = true;
            file.close();
        }
    }

    @Serdeable
    @ParquetSchema
    record Item(int id, String name) {
    }

    @Serdeable
    record Plain(String name) {
    }

    @Serdeable
    record Visit(int id, Place place) {
    }

    @Serdeable
    record Place(String city, String zip) {
    }

    @Serdeable
    @ParquetSchema
    record Price(@ParquetField(precision = 9, scale = 2) BigDecimal amount) {
    }

    @Serdeable
    @ParquetSchema
    record Event(@ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED, bloomFilter = true) long id, long value) {
    }

    @Serdeable
    record Pet(String name, Owner owner) {
    }

    @Serdeable
    @JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
    record Owner(int id, @Nullable String name) {
    }

    @Serdeable
    @ParquetSchema
    static class Parent {
        private final int id;

        Parent(int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }
    }

    @Serdeable
    @ParquetSchema
    static class Child extends Parent {
        private final int age;

        Child(int id, int age) {
            super(id);
            this.age = age;
        }

        public int getAge() {
            return age;
        }
    }

    @Serdeable
    @ParquetSchema
    record Fragile(String name) {

        @Override
        public String name() {
            if (name.equals("broken")) {
                throw new UnsupportedOperationException("This part is broken");
            }
            return name;
        }
    }

    @Serdeable
    record Foreign(String code) {
    }

    @Singleton
    @Requires(property = "spec.name", value = "ParquetMapperTest")
    static class ForeignSchema implements ParquetSchemaDefinition<Foreign> {

        @Override
        public Argument<Foreign> type() {
            return Argument.of(Foreign.class);
        }

        @Override
        public FileSchema schema() {
            return FileSchema.builder("foreign").primitive("code", LogicalType.string(), RepetitionType.REQUIRED).build();
        }
    }
}
