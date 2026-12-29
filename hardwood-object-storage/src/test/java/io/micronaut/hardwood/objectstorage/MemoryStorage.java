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

import io.micronaut.objectstorage.ObjectStorageEntry;
import io.micronaut.objectstorage.ObjectStorageException;
import io.micronaut.objectstorage.ObjectStorageOperations;
import io.micronaut.objectstorage.range.ContentRange;
import io.micronaut.objectstorage.range.ObjectModifiedException;
import io.micronaut.objectstorage.range.ObjectStorageRange;
import io.micronaut.objectstorage.range.RangeNotSatisfiableException;
import io.micronaut.objectstorage.range.RangedObjectStorageOperations;
import io.micronaut.objectstorage.range.RetrieveRangeRequest;
import io.micronaut.objectstorage.request.UploadRequest;
import io.micronaut.objectstorage.response.UploadResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Keeps objects in memory and records the ranges that are requested.
 */
final class MemoryStorage implements ObjectStorageOperations<Object, Object, Object>, RangedObjectStorageOperations<byte[]> {

    final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    final Map<String, String> eTags = new ConcurrentHashMap<>();
    final Map<String, String> contentTypes = new ConcurrentHashMap<>();
    final List<ContentRange> ranges = new CopyOnWriteArrayList<>();
    final AtomicInteger open = new AtomicInteger();
    boolean ignoresETags;
    boolean hasETags = true;
    int missingBytes;
    long delayMillis;
    Consumer<UploadRequest> afterUpload = request -> { };
    RuntimeException failure;

    void put(String key, byte[] content) {
        objects.put(key, content);
        eTags.merge(key, "1", (old, one) -> old + one);
    }

    @Override
    public Optional<ObjectStorageRange<byte[]>> retrieveRange(RetrieveRangeRequest request) {
        if (failure != null) {
            throw failure;
        }
        byte[] content = objects.get(request.key());
        if (content == null) {
            return Optional.empty();
        }
        String eTag = hasETags ? eTags.get(request.key()) : null;
        if (!ignoresETags && request.eTag() != null && !request.eTag().equals(eTag)) {
            throw new ObjectModifiedException(request, null);
        }
        ContentRange range = request.range().resolve(content.length)
            .orElseThrow(() -> new RangeNotSatisfiableException(request, null));
        ranges.add(range);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(delayMillis));
        open.incrementAndGet();
        InputStream in = new ByteArrayInputStream(content, (int) range.offset(), (int) range.length() - missingBytes) {
            private final AtomicBoolean closed = new AtomicBoolean();

            @Override
            public void close() {
                if (closed.compareAndSet(false, true)) {
                    open.decrementAndGet();
                }
            }
        };
        return Optional.of(new Range(request.key(), content, in, range, Optional.ofNullable(eTag)));
    }

    @Override
    public UploadResponse<Object> upload(UploadRequest request) {
        if (failure != null) {
            throw failure;
        }
        try (InputStream in = request.getInputStream()) {
            put(request.getKey(), in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        afterUpload.accept(request);
        request.getContentType().ifPresent(type -> contentTypes.put(request.getKey(), type));
        return UploadResponse.of(request.getKey(), eTags.get(request.getKey()), "");
    }

    @Override
    public UploadResponse<Object> upload(UploadRequest request, Consumer<Object> requestConsumer) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <E extends ObjectStorageEntry<?>> Optional<E> retrieve(String key) {
        throw new ObjectStorageException("The whole object must not be read");
    }

    @Override
    public Object delete(String key) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean exists(String key) {
        return objects.containsKey(key);
    }

    @Override
    public Set<String> listObjects() {
        return objects.keySet();
    }

    @Override
    public void copy(String sourceKey, String destinationKey) {
        throw new UnsupportedOperationException();
    }

    private record Range(String key, byte[] content, InputStream inputStream, ContentRange contentRange, Optional<String> eTag)
        implements ObjectStorageRange<byte[]> {

        @Override
        public String getKey() {
            return key;
        }

        @Override
        public InputStream getInputStream() {
            return inputStream;
        }

        @Override
        public byte[] getNativeEntry() {
            return content;
        }

        @Override
        public ContentRange getContentRange() {
            return contentRange;
        }

        @Override
        public Optional<String> getETag() {
            return eTag;
        }
    }
}
