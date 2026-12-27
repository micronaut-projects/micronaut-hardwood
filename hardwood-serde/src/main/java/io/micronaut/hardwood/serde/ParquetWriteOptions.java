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

import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.WriterConfig;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Per-file options for writing Parquet records with {@link ParquetMapper}.
 *
 * @since 1.0.0
 */
public final class ParquetWriteOptions {

    private static final ParquetWriteOptions DEFAULTS = builder().build();

    private final @Nullable FileSchema schema;
    private final @Nullable Consumer<WriterConfig.Builder> writerConfig;
    private final Map<String, String> metadata;
    private final @Nullable Class<?> view;

    private ParquetWriteOptions(@Nullable FileSchema schema,
                                @Nullable Consumer<WriterConfig.Builder> writerConfig,
                                Map<String, String> metadata,
                                @Nullable Class<?> view) {
        this.schema = schema;
        this.writerConfig = writerConfig;
        this.metadata = metadata;
        this.view = view;
    }

    /**
     * @return The default write options
     */
    public static ParquetWriteOptions defaults() {
        return DEFAULTS;
    }

    /**
     * @return A new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @return An explicit schema overriding the registered {@link io.micronaut.hardwood.ParquetSchemaDefinition}, or null
     */
    public @Nullable FileSchema schema() {
        return schema;
    }

    /**
     * @return A customizer applied to the file's {@link WriterConfig.Builder}, or null
     */
    public @Nullable Consumer<WriterConfig.Builder> writerConfig() {
        return writerConfig;
    }

    /**
     * @return Key-value metadata entries written into the Parquet file footer
     */
    public Map<String, String> metadata() {
        return metadata;
    }

    /**
     * @return The Micronaut Serialization view class, or null
     */
    public @Nullable Class<?> view() {
        return view;
    }

    /**
     * Builder for {@link ParquetWriteOptions}.
     *
     * @since 1.0.0
     */
    public static final class Builder {

        private @Nullable FileSchema schema;
        private @Nullable Consumer<WriterConfig.Builder> writerConfig;
        private final Map<String, String> metadata = new LinkedHashMap<>();
        private @Nullable Class<?> view;

        private Builder() {
        }

        /**
         * Override the schema used for this file instead of resolving a {@link io.micronaut.hardwood.ParquetSchemaDefinition} bean.
         *
         * @param schema The Parquet schema
         * @return This builder
         */
        public Builder schema(FileSchema schema) {
            this.schema = Objects.requireNonNull(schema, "schema");
            return this;
        }

        /**
         * Customize the {@link WriterConfig.Builder} used for this file (after application defaults and schema configuration).
         *
         * @param writerConfig The customizer
         * @return This builder
         */
        public Builder writerConfig(Consumer<WriterConfig.Builder> writerConfig) {
            this.writerConfig = Objects.requireNonNull(writerConfig, "writerConfig");
            return this;
        }

        /**
         * Add a key-value metadata entry to the Parquet file footer.
         *
         * @param key   The metadata key
         * @param value The metadata value
         * @return This builder
         */
        public Builder metadata(String key, String value) {
            this.metadata.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
            return this;
        }

        /**
         * Add multiple key-value metadata entries to the Parquet file footer.
         *
         * @param metadata The metadata entries
         * @return This builder
         */
        public Builder metadata(Map<String, String> metadata) {
            Objects.requireNonNull(metadata, "metadata").forEach(this::metadata);
            return this;
        }

        /**
         * Set the Micronaut Serialization view used when encoding records.
         *
         * @param view The view class
         * @return This builder
         */
        public Builder view(Class<?> view) {
            this.view = Objects.requireNonNull(view, "view");
            return this;
        }

        /**
         * Build the immutable options instance.
         *
         * @return The write options
         */
        public ParquetWriteOptions build() {
            Map<String, String> copy = metadata.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
            return new ParquetWriteOptions(schema, writerConfig, copy, view);
        }
    }
}
