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

import dev.hardwood.OutputFile;
import io.micronaut.objectstorage.request.FileUploadRequest;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObjectStorageOutputFileTest {

    private static final String KEY = "2026/data.parquet";

    private final MemoryStorage storage = new MemoryStorage();
    private final OutputFile file = new ParquetObjectStorage(storage, "reports").outputFile(KEY);
    private final Set<Path> before = temporaryFiles();

    @Test
    void uploadsTheContentWhenItIsClosed() throws IOException {
        file.create();
        file.write(ByteBuffer.wrap(new byte[] {1, 2}));
        file.write(ByteBuffer.wrap(new byte[] {3}));
        assertTrue(storage.objects.isEmpty());

        file.close();
        assertArrayEquals(new byte[] {1, 2, 3}, storage.objects.get(KEY));
        assertEquals("application/vnd.apache.parquet", storage.contentTypes.get(KEY));
        assertEquals(3, file.length());
        assertEquals(before, temporaryFiles());
    }

    @Test
    void uploadsNothingWhenItIsDiscarded() throws IOException {
        storage.put(KEY, new byte[] {9});
        file.create();
        file.write(ByteBuffer.wrap(new byte[] {1, 2}));
        file.discard();
        file.close();
        assertArrayEquals(new byte[] {9}, storage.objects.get(KEY));
        assertEquals(before, temporaryFiles());
    }

    @Test
    void deletesTheTemporaryFileWhenTheUploadFails() throws IOException {
        file.create();
        file.write(ByteBuffer.wrap(new byte[] {1, 2}));
        storage.failure = new IllegalStateException("unavailable");
        IOException e = assertThrows(IOException.class, file::close);
        assertEquals("Failed to upload reports:2026/data.parquet: unavailable", e.getMessage());
        assertSame(storage.failure, e.getCause());
        assertEquals(before, temporaryFiles());
    }

    @Test
    void isUploadedEvenIfTheTemporaryFileCannotBeDeleted() throws IOException {
        List<Path> temporary = new ArrayList<>();
        storage.afterUpload = request -> {
            Path path = ((FileUploadRequest) request).getPath();
            temporary.add(path);
            try {
                Files.delete(path);
                Files.createDirectory(path);
                Files.createFile(path.resolve("content"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        try {
            file.create();
            file.write(ByteBuffer.wrap(new byte[] {1, 2}));
            file.close();
            assertArrayEquals(new byte[] {1, 2}, storage.objects.get(KEY));
            assertEquals(2, file.length());
        } finally {
            Files.delete(temporary.getFirst().resolve("content"));
            Files.delete(temporary.getFirst());
        }
    }

    private static Set<Path> temporaryFiles() {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(path -> path.getFileName().toString().startsWith("micronaut-hardwood-")).collect(Collectors.toSet());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
