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
package io.micronaut.hardwood.objectstorage;

import dev.hardwood.InputFile;
import dev.hardwood.reader.ParquetReadException;
import io.micronaut.objectstorage.ObjectStorageException;
import io.micronaut.objectstorage.ObjectStorageOperations;
import io.micronaut.objectstorage.range.ContentRange;
import org.junit.jupiter.api.Test;

import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObjectStorageInputFileTest {

    private static final String KEY = "data.parquet";
    private static final int END = ObjectStorageInputFile.END_LENGTH;

    private final MemoryStorage storage = new MemoryStorage();
    private final byte[] content = new byte[3 * END];
    private final InputFile file = new ParquetObjectStorage(storage, "reports").inputFile(KEY);

    ObjectStorageInputFileTest() {
        new Random(1).nextBytes(content);
        storage.put(KEY, content);
    }

    @Test
    void readsTheEndOfTheObjectWhenItIsOpenedAndTheRestOnRequest() throws IOException {
        file.open();
        file.open();
        assertEquals(content.length, file.length());
        assertEquals(Optional.of("1"), file.identity());
        assertEquals("reports:data.parquet", file.name());
        assertRange(content.length - 8, 8);
        assertRange(2 * END + 1, END - 1);
        assertRange(2 * END, END);
        assertRange(content.length, 0);
        assertRange(0, 0);
        assertEquals(List.of(new ContentRange(2 * END, END, content.length)), storage.ranges);

        assertRange(0, 4);
        assertRange(2 * END - 1, 2);
        // Hardwood holds the end itself once it has read all of it
        assertRange(content.length - 8, 8);
        assertEquals(List.of(
            new ContentRange(0, 4, content.length),
            new ContentRange(2 * END - 1, 2, content.length),
            new ContentRange(content.length - 8, 8, content.length)), storage.ranges.subList(1, 4));

        file.close();
        assertEquals(0, storage.open.get());
    }

    @Test
    void readsAnObjectThatIsSmallerThanTheEndWithOneRequest() throws IOException {
        storage.put(KEY, new byte[] {1, 2, 3});
        file.open();
        assertEquals(3, file.length());
        assertEquals(ByteBuffer.wrap(new byte[] {2, 3}), file.readRange(1, 2));
        assertEquals(1, storage.ranges.size());
    }

    @Test
    void hasNothingBeforeItIsOpened() throws IOException {
        assertThrows(IllegalStateException.class, file::length);
        assertThrows(IllegalStateException.class, file::identity);
        assertThrows(IllegalStateException.class, () -> file.readRange(0, 1));
        file.close();
        assertTrue(storage.ranges.isEmpty());
    }

    @Test
    void readsTheObjectThatIsThereWhenItIsOpenedAgain() throws IOException {
        file.open();
        file.close();
        assertThrows(IllegalStateException.class, file::length);

        storage.put(KEY, new byte[] {1, 2, 3});
        file.open();
        assertEquals(3, file.length());
        assertEquals(Optional.of("11"), file.identity());
        assertEquals(ByteBuffer.wrap(new byte[] {1, 2, 3}), file.readRange(0, 3));
    }

    @Test
    void readsTheEndOnceIfSeveralThreadsOpenTheFile() throws Exception {
        storage.delayMillis = 50;
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            Callable<Long> open = () -> {
                file.open();
                return file.length();
            };
            for (Future<Long> length : threads.invokeAll(Collections.nCopies(4, open))) {
                assertEquals(content.length, length.get());
            }
        }
        assertEquals(1, storage.ranges.size());
    }

    @Test
    void refusesARangeOutsideOfTheObject() throws IOException {
        file.open();
        assertThrows(IndexOutOfBoundsException.class, () -> file.readRange(-1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> file.readRange(0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> file.readRange(content.length, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> file.readRange(content.length - 1, 2));
        assertEquals(1, storage.ranges.size());
    }

    @Test
    void refusesAnObjectThatWasReplaced() throws IOException {
        file.open();
        storage.put(KEY, new byte[content.length]);
        ParquetReadException e = assertThrows(ParquetReadException.class, () -> file.readRange(0, 4));
        assertEquals("reports:data.parquet was replaced after it was opened", e.getMessage());
    }

    @Test
    void refusesAnObjectThatWasReplacedIfTheStorageDoesNotCompareETags() throws IOException {
        storage.ignoresETags = true;
        file.open();
        storage.put(KEY, new byte[content.length]);
        assertThrows(ParquetReadException.class, () -> file.readRange(0, 4));
        assertEquals(0, storage.open.get());
    }

    @Test
    void refusesAnObjectWithAnotherSizeIfTheStorageHasNoETags() throws IOException {
        storage.hasETags = false;
        file.open();
        assertEquals(Optional.empty(), file.identity());
        assertRange(0, 4);
        storage.put(KEY, new byte[content.length + 1]);
        assertThrows(ParquetReadException.class, () -> file.readRange(0, 4));
        assertEquals(0, storage.open.get());
    }

    /**
     * The limit that {@link ParquetObjectStorage#inputFile(String)} describes.
     */
    @Test
    void cannotNoticeAnotherObjectOfTheSameSizeIfTheStorageHasNoETags() throws IOException {
        storage.hasETags = false;
        file.open();
        storage.put(KEY, new byte[content.length]);
        assertEquals(ByteBuffer.allocate(4), file.readRange(0, 4));
        assertRange(content.length - 8, 8);
    }

    @Test
    void keepsItsBytesFromBeingChangedThroughABuffer() throws IOException {
        file.open();
        ByteBuffer range = file.readRange(content.length - 8, 8);
        assertThrows(ReadOnlyBufferException.class, () -> range.put(0, (byte) ~content[content.length - 8]));
        assertRange(content.length - 9, 9);
    }

    @Test
    void refusesContentThatIsTooShort() throws IOException {
        file.open();
        storage.missingBytes = 1;
        EOFException e = assertThrows(EOFException.class, () -> file.readRange(0, 4));
        assertEquals("Expected 4 bytes of reports:data.parquet but received 3", e.getMessage());
        assertEquals(0, storage.open.get());
    }

    @Test
    void namesAnObjectThatDoesNotExist() {
        InputFile missing = new ParquetObjectStorage(storage, null).inputFile("missing.parquet");
        assertEquals("missing.parquet", assertThrows(NoSuchFileException.class, missing::open).getFile());
    }

    @Test
    void refusesAnEmptyObject() {
        storage.put(KEY, new byte[0]);
        IOException e = assertThrows(IOException.class, file::open);
        assertTrue(e.getMessage().startsWith("Failed to open reports:data.parquet: "), e.getMessage());
    }

    @Test
    void reportsAFailureOfTheStorage() throws IOException {
        ObjectStorageException failure = new ObjectStorageException("unavailable");
        storage.failure = failure;
        assertSame(failure, assertThrows(IOException.class, file::open).getCause());

        storage.failure = null;
        file.open();
        storage.failure = failure;
        IOException e = assertThrows(IOException.class, () -> file.readRange(1, 4));
        assertSame(failure, e.getCause());
        assertEquals("Failed to read 4 bytes at 1 of reports:data.parquet: unavailable", e.getMessage());
    }

    @Test
    void refusesAStorageWithoutRanges() {
        ObjectStorageOperations<?, ?, ?> operations = (ObjectStorageOperations<?, ?, ?>) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {ObjectStorageOperations.class}, (proxy, method, args) -> null);
        ParquetObjectStorage files = new ParquetObjectStorage(operations, "reports");
        assertThrows(UnsupportedOperationException.class, () -> files.inputFile(KEY));
    }

    private void assertRange(int offset, int length) throws IOException {
        ByteBuffer range = file.readRange(offset, length);
        assertTrue(range.isDirect());
        assertEquals(0, range.position());
        assertEquals(length, range.remaining());
        byte[] expected = new byte[length];
        System.arraycopy(content, offset, expected, 0, length);
        byte[] actual = new byte[length];
        range.get(actual);
        assertArrayEquals(expected, actual);
    }
}
