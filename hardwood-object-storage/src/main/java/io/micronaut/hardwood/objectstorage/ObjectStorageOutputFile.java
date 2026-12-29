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

import dev.hardwood.AbstractOutputFile;
import io.micronaut.objectstorage.ObjectStorageOperations;
import io.micronaut.objectstorage.request.FileUploadRequest;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

/**
 * Writes a temporary file and uploads it when it is complete. Object storage needs the length of an object before its
 * content, and has no way to take back what was uploaded, that all providers share.
 */
final class ObjectStorageOutputFile extends AbstractOutputFile {

    static final String CONTENT_TYPE = "application/vnd.apache.parquet";

    private final ObjectStorageOperations<?, ?, ?> operations;
    private final String key;
    private final String name;
    private @Nullable Path file;
    private @Nullable FileChannel channel;

    ObjectStorageOutputFile(ObjectStorageOperations<?, ?, ?> operations, String key, String name) {
        super(name);
        this.operations = operations;
        this.key = key;
        this.name = name;
    }

    @Override
    protected void doCreate() throws IOException {
        Path temporary = Files.createTempFile("micronaut-hardwood-", ".parquet");
        try {
            channel = FileChannel.open(temporary, StandardOpenOption.WRITE);
        } catch (IOException e) {
            Files.deleteIfExists(temporary);
            throw e;
        }
        file = temporary;
    }

    @Override
    protected void doWrite(ByteBuffer data) throws IOException {
        while (data.hasRemaining()) {
            channel.write(data);
        }
    }

    @Override
    protected void doClose() throws IOException {
        channel.close();
        try {
            operations.upload(new FileUploadRequest(key, CONTENT_TYPE, file, Map.of()));
        } catch (RuntimeException e) {
            // Not every provider translates the exceptions of its client
            throw new IOException("Failed to upload " + name + ": " + e.getMessage(), e);
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // The object is complete, so this is no reason to report that writing it failed
            file.toFile().deleteOnExit();
        }
    }

    @Override
    protected void doDiscard() throws IOException {
        try {
            channel.close();
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
