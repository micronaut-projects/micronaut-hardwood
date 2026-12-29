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
import io.micronaut.objectstorage.range.ByteRange;
import io.micronaut.objectstorage.range.ObjectModifiedException;
import io.micronaut.objectstorage.range.ObjectStorageRange;
import io.micronaut.objectstorage.range.RangedObjectStorageOperations;
import io.micronaut.objectstorage.range.RetrieveRangeRequest;
import org.jspecify.annotations.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.NoSuchFileException;
import java.util.Objects;
import java.util.Optional;

/**
 * Reads an object with a request for each range that Hardwood asks for.
 */
final class ObjectStorageInputFile implements InputFile {

    /**
     * How much Hardwood reads of the end of a file, where the footer is, before anything else. With the same length, the
     * request that gets the size of the object is the only one for that.
     */
    static final int END_LENGTH = 256 * 1024;

    private final RangedObjectStorageOperations<?> operations;
    private final String key;
    private final String name;
    private volatile @Nullable Opened opened;
    /**
     * The last bytes of the object, until Hardwood has read all of them, because it keeps them itself from then on.
     */
    private volatile @Nullable ByteBuffer end;

    ObjectStorageInputFile(RangedObjectStorageOperations<?> operations, String key, String name) {
        this.operations = operations;
        this.key = key;
        this.name = name;
    }

    @Override
    public synchronized void open() throws IOException {
        if (opened != null) {
            return;
        }
        try {
            ObjectStorageRange<?> range = retrieve(ByteRange.last(END_LENGTH), null);
            // Callers get views of it, which must not change it for each other
            end = read(range, Math.toIntExact(range.getContentRange().length())).asReadOnlyBuffer();
            opened = new Opened(range.getContentRange().objectSize(), range.getETag().orElse(null));
        } catch (ObjectStorageException e) {
            throw new IOException("Failed to open " + name + ": " + e.getMessage(), e);
        }
    }

    @Override
    public ByteBuffer readRange(long offset, int length) throws IOException {
        Opened file = opened();
        Objects.checkFromIndexSize(offset, length, file.length);
        if (length == 0) {
            return ByteBuffer.allocateDirect(0);
        }
        ByteBuffer last = end;
        if (last != null && offset >= file.length - last.limit()) {
            if (length == last.limit()) {
                end = null;
            }
            return last.slice(Math.toIntExact(offset - (file.length - last.limit())), length);
        }
        try {
            ObjectStorageRange<?> range = retrieve(ByteRange.of(offset, length), file.eTag);
            if (range.getContentRange().objectSize() != file.length || !Objects.equals(range.getETag().orElse(null), file.eTag)) {
                range.getInputStream().close();
                throw changed(null);
            }
            return read(range, length);
        } catch (ObjectModifiedException e) {
            throw changed(e);
        } catch (ObjectStorageException e) {
            throw new IOException("Failed to read " + length + " bytes at " + offset + " of " + name + ": " + e.getMessage(), e);
        }
    }

    @Override
    public long length() {
        return opened().length;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Optional<String> identity() {
        return Optional.ofNullable(opened().eTag);
    }

    @Override
    public synchronized void close() {
        // No connection is held between two requests. The object can be another one when the file is opened again.
        end = null;
        opened = null;
    }

    private ObjectStorageRange<?> retrieve(ByteRange range, @Nullable String eTag) throws IOException {
        Optional<? extends ObjectStorageRange<?>> found = operations.retrieveRange(new RetrieveRangeRequest(key, range, eTag));
        if (found.isEmpty()) {
            throw new NoSuchFileException(name);
        }
        return found.get();
    }

    /**
     * Copies the content into a direct buffer, which the decompressors that are native code need.
     */
    private ByteBuffer read(ObjectStorageRange<?> range, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocateDirect(length);
        try (InputStream content = range.getInputStream(); ReadableByteChannel channel = Channels.newChannel(content)) {
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) == -1) {
                    throw new EOFException("Expected " + length + " bytes of " + name + " but received " + buffer.position());
                }
            }
        }
        return buffer.flip();
    }

    private ParquetReadException changed(@Nullable ObjectModifiedException cause) {
        return new ParquetReadException(name + " was replaced after it was opened", cause);
    }

    private Opened opened() {
        Opened file = opened;
        if (file == null) {
            throw new IllegalStateException(name + " is not open");
        }
        return file;
    }

    /**
     * What is known of the object since it was opened.
     *
     * @param length the size of the object
     * @param eTag the ETag of the object, if the storage has one
     */
    private record Opened(long length, @Nullable String eTag) {
    }
}
