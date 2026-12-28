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
package io.micronaut.hardwood.processor;

import dev.hardwood.HardwoodContext;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ColumnEncoding;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How a column is stored, which is not part of its schema.
 *
 * @param encoding    The encoding, or null if it is not set
 * @param bloomFilter Whether the column has a Bloom filter, or null if it is not set
 */
@Internal
record Storage(@Nullable ColumnEncoding encoding, @Nullable Boolean bloomFilter) {

    static final Storage DEFAULT = new Storage(null, null);

    private static final String COLUMN = "column";
    // Shared zero-thread context so compile-time validation never spawns Hardwood worker threads
    private static final HardwoodContext VALIDATION_CONTEXT = HardwoodContext.create(0);
    private static final Map<ValidationKey, Boolean> ACCEPTED_CACHE = new ConcurrentHashMap<>();

    /**
     * These settings, with those that are not set taken from others.
     *
     * @param other The other settings
     * @return The settings that apply
     */
    Storage or(Storage other) {
        return new Storage(encoding != null ? encoding : other.encoding, bloomFilter != null ? bloomFilter : other.bloomFilter);
    }

    /**
     * @return Whether nothing is set that a writer has to know
     */
    boolean isDefault() {
        return (encoding == null || encoding == ColumnEncoding.AUTO) && !hasBloomFilter();
    }

    /**
     * @return Whether the column has a Bloom filter
     */
    boolean hasBloomFilter() {
        return Boolean.TRUE.equals(bloomFilter);
    }

    /**
     * Whether Hardwood can store a column in this way. It decides that when it creates a writer, so this
     * creates one for the column alone.
     *
     * @param leaf The type of the column
     * @return What is wrong with a setting, or null if all apply
     */
    @Nullable String unsupported(ColumnType leaf) {
        if (encoding != null && encoding != ColumnEncoding.AUTO && !isAccepted(leaf, encoding, false)) {
            return "sets the encoding " + encoding + ", which its column type does not support";
        }
        if (hasBloomFilter() && !isAccepted(leaf, null, true)) {
            return "sets a Bloom filter, which its column type does not support";
        }
        return null;
    }

    private static boolean isAccepted(ColumnType leaf, @Nullable ColumnEncoding encoding, boolean bloomFilter) {
        return ACCEPTED_CACHE.computeIfAbsent(new ValidationKey(leaf, encoding, bloomFilter), key -> {
            WriterConfig.Builder config = WriterConfig.builder();
            if (key.encoding() != null) {
                config.columnEncoding(COLUMN, key.encoding());
            }
            if (key.bloomFilter()) {
                config.bloomFilter(COLUMN);
            }
            FileSchema.Builder schema = FileSchema.builder(COLUMN);
            switch (key.leaf()) {
                case ColumnType.Physical physical -> schema.primitive(COLUMN, physical.type(), RepetitionType.REQUIRED);
                case ColumnType.Logical logical -> schema.primitive(COLUMN, logical.type(), RepetitionType.REQUIRED);
                default -> throw new IllegalArgumentException("Not a leaf: " + key.leaf());
            }
            FileSchema column = schema.build();
            try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.inMemory(), column, VALIDATION_CONTEXT, config
                .compression(Compression.uncompressed())
                .rowGroupTargetRows(1)
                .rowGroupBufferTargetBytes(1)
                .build())) {
                writer.abort();
                return true;
            } catch (IllegalArgumentException e) {
                return false;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private record ValidationKey(ColumnType leaf, @Nullable ColumnEncoding encoding, boolean bloomFilter) {
    }
}
