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
package io.micronaut.hardwood;

import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.core.type.Argument;

/**
 * The Parquet schema of a Java type.
 *
 * <p>Implementations are generated at compile time for types annotated with
 * {@link io.micronaut.hardwood.annotation.ParquetSchema} and are beans, so the schema of {@code Person}
 * can be injected as {@code ParquetSchemaDefinition<Person>}. Declare a bean of this type by hand to
 * supply the schema of a type that cannot be annotated.</p>
 *
 * @param <T> The Java type
 * @since 1.0.0
 */
public interface ParquetSchemaDefinition<T> {

    /**
     * The type the schema describes.
     *
     * @return The Java type
     */
    Argument<T> type();

    /**
     * The schema files of this type are written with.
     *
     * @return The Parquet schema
     */
    FileSchema schema();

    /**
     * Add what the type says about how its columns are stored, such as
     * {@link io.micronaut.hardwood.annotation.ParquetField#encoding()}, to the configuration of a file.
     * This is not part of the schema.
     *
     * @param config The configuration of the file
     * @return The same configuration
     */
    default WriterConfig.Builder configure(WriterConfig.Builder config) {
        return config;
    }
}
