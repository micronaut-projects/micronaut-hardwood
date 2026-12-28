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

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import io.micronaut.core.type.Argument;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes the records of Parquet files with Micronaut Serialization.
 *
 * <p>This is not an {@link io.micronaut.serde.ObjectMapper}, because a Parquet file holds any number of
 * records and not a single value.</p>
 *
 * @since 1.0.0
 */
public interface ParquetMapper {

    /**
     * Get a mapper that is shared by all code that has no application context, such as a library or a script.
     * It finds the generated schemas and other classes that implement
     * {@link io.micronaut.hardwood.ParquetSchemaDefinition}, but no serializers, factories or other beans that an
     * application declares, and has the default configuration.
     *
     * <p>The first call creates the mapper with the context class loader of its thread. Where code with several
     * class loaders shares this library, such as plugins, use {@link #create(Map, String...)}.</p>
     *
     * <p>In a Micronaut application, inject the mapper instead.</p>
     *
     * @return The default mapper
     */
    static ParquetMapper getDefault() {
        return StandaloneParquetMapper.getDefault();
    }

    /**
     * Create a mapper for code that has no application context, with a configuration and beans of its own. It has
     * threads of its own too, so create it once and not for every file.
     *
     * @param configuration The configuration, such as {@code micronaut.hardwood.threads}. Nothing is read from
     *                      elsewhere, neither from a file nor from the environment, and no environment is active
     * @param packageNames  The packages with serializers, factories and other beans that the mapper uses. It finds
     *                      the classes that the default mapper finds without them
     * @return The new mapper, which has to be closed after the files that it opened
     */
    static CloseableParquetMapper create(Map<String, Object> configuration, String... packageNames) {
        return StandaloneParquetMapper.create(configuration, List.of(packageNames));
    }

    /**
     * Create a file for the records of a type.
     *
     * @param file The file to write
     * @param type The type, which is annotated with {@link io.micronaut.hardwood.annotation.ParquetSchema}
     *             or has a {@link io.micronaut.hardwood.ParquetSchemaDefinition} bean
     * @param <T>  The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if there is no schema for the type, or several and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(OutputFile file, Class<T> type) throws IOException {
        return writer(file, Argument.of(type), ParquetWriteOptions.defaults());
    }

    /**
     * Create a file for the records of a type.
     *
     * @param file    The file to write
     * @param type    The type, which is annotated with {@link io.micronaut.hardwood.annotation.ParquetSchema}
     *                or has a {@link io.micronaut.hardwood.ParquetSchemaDefinition} bean
     * @param options Per-file write options
     * @param <T>     The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if the options have no schema, and there is none for the type or several
     *                                  and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(OutputFile file, Class<T> type, ParquetWriteOptions options) throws IOException {
        return writer(file, Argument.of(type), options);
    }

    /**
     * Create a file for the records of a type.
     *
     * @param file The file to write
     * @param type The type, which is annotated with {@link io.micronaut.hardwood.annotation.ParquetSchema}
     *             or has a {@link io.micronaut.hardwood.ParquetSchemaDefinition} bean
     * @param <T>  The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if there is no schema for the type, or several and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(OutputFile file, Argument<T> type) throws IOException {
        return writer(file, type, ParquetWriteOptions.defaults());
    }

    /**
     * Create a file for the records of a type.
     *
     * @param file    The file to write
     * @param type    The type, which is annotated with {@link io.micronaut.hardwood.annotation.ParquetSchema}
     *                or has a {@link io.micronaut.hardwood.ParquetSchemaDefinition} bean
     * @param options Per-file write options
     * @param <T>     The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if the options have no schema, and there is none for the type or several
     *                                  and none is primary
     */
    <T> ParquetRecordWriter<T> writer(OutputFile file, Argument<T> type, ParquetWriteOptions options) throws IOException;

    /**
     * Create a file at the given path for the records of a type.
     *
     * @param path The path to write
     * @param type The type
     * @param <T>  The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if there is no schema for the type, or several and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(Path path, Class<T> type) throws IOException {
        return writer(OutputFile.of(path), Argument.of(type), ParquetWriteOptions.defaults());
    }

    /**
     * Create a file at the given path for the records of a type.
     *
     * @param path    The path to write
     * @param type    The type
     * @param options Per-file write options
     * @param <T>     The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if the options have no schema, and there is none for the type or several
     *                                  and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(Path path, Class<T> type, ParquetWriteOptions options) throws IOException {
        return writer(OutputFile.of(path), Argument.of(type), options);
    }

    /**
     * Create a file at the given path for the records of a type.
     *
     * @param path The path to write
     * @param type The type
     * @param <T>  The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if there is no schema for the type, or several and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(Path path, Argument<T> type) throws IOException {
        return writer(OutputFile.of(path), type, ParquetWriteOptions.defaults());
    }

    /**
     * Create a file at the given path for the records of a type.
     *
     * @param path    The path to write
     * @param type    The type
     * @param options Per-file write options
     * @param <T>     The type
     * @return The writer, which has to be closed to complete the file
     * @throws IOException              if the file cannot be created or the type cannot be serialized
     * @throws IllegalArgumentException if the options have no schema, and there is none for the type or several
     *                                  and none is primary
     */
    default <T> ParquetRecordWriter<T> writer(Path path, Argument<T> type, ParquetWriteOptions options) throws IOException {
        return writer(OutputFile.of(path), type, options);
    }

    /**
     * Open a file to read its records. The file is read by its own schema, so the type does not need one,
     * and the file can have other columns than the type has properties.
     *
     * @param file The file to read, which the reader closes
     * @param type The type of the records
     * @param <T>  The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(InputFile file, Class<T> type) throws IOException {
        return reader(file, Argument.of(type), ParquetReadOptions.defaults());
    }

    /**
     * Open a file to read its records.
     *
     * @param file    The file to read, which the reader closes
     * @param type    The type of the records
     * @param options Per-file read options
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(InputFile file, Class<T> type, ParquetReadOptions options) throws IOException {
        return reader(file, Argument.of(type), options);
    }

    /**
     * Open a file to read its records. The file is read by its own schema, so the type does not need one,
     * and the file can have other columns than the type has properties.
     *
     * @param file The file to read, which the reader closes
     * @param type The type of the records
     * @param <T>  The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(InputFile file, Argument<T> type) throws IOException {
        return reader(file, type, ParquetReadOptions.defaults());
    }

    /**
     * Open a file to read its records.
     *
     * @param file    The file to read, which the reader closes
     * @param type    The type of the records
     * @param options Per-file read options
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    <T> ParquetRecordReader<T> reader(InputFile file, Argument<T> type, ParquetReadOptions options) throws IOException;

    /**
     * Open several files to read their records as if they were in one. Hardwood loads the next
     * file while the records of one are read.
     *
     * <p>The schema of the first file is used for all of them. A column that is read has to be in every file,
     * with the same type; otherwise the iteration that gets to such a file throws a
     * {@link dev.hardwood.reader.SchemaIncompatibleException}. Other columns can differ.</p>
     *
     * @param files The files to read in this order, at least one, which the reader closes
     * @param type  The type of the records
     * @param <T>   The type
     * @return The reader, which has to be closed
     * @throws IOException              if the first file cannot be read, the type cannot be deserialized, or the
     *                                  first file has no column for a property that the type requires
     * @throws IllegalArgumentException if there are no files
     */
    default <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Class<T> type) throws IOException {
        return reader(files, Argument.of(type), ParquetReadOptions.defaults());
    }

    /**
     * Open several files to read their records as if they were in one. Hardwood loads the next
     * file while the records of one are read.
     *
     * <p>The schema of the first file is used for all of them. A column that is read has to be in every file,
     * with the same type; otherwise the iteration that gets to such a file throws a
     * {@link dev.hardwood.reader.SchemaIncompatibleException}. Other columns can differ.</p>
     *
     * @param files   The files to read in this order, at least one, which the reader closes
     * @param type    The type of the records
     * @param options Read options, which apply to all files together
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException              if the first file cannot be read, the type cannot be deserialized, or the
     *                                  first file has no column for a property that the type requires
     * @throws IllegalArgumentException if there are no files, or several with an option for a single file
     */
    default <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Class<T> type, ParquetReadOptions options) throws IOException {
        return reader(files, Argument.of(type), options);
    }

    /**
     * Open several files to read their records as if they were in one. Hardwood loads the next
     * file while the records of one are read.
     *
     * <p>The schema of the first file is used for all of them. A column that is read has to be in every file,
     * with the same type; otherwise the iteration that gets to such a file throws a
     * {@link dev.hardwood.reader.SchemaIncompatibleException}. Other columns can differ.</p>
     *
     * @param files The files to read in this order, at least one, which the reader closes
     * @param type  The type of the records
     * @param <T>   The type
     * @return The reader, which has to be closed
     * @throws IOException              if the first file cannot be read, the type cannot be deserialized, or the
     *                                  first file has no column for a property that the type requires
     * @throws IllegalArgumentException if there are no files
     */
    default <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Argument<T> type) throws IOException {
        return reader(files, type, ParquetReadOptions.defaults());
    }

    /**
     * Open several files to read their records as if they were in one. Hardwood loads the next
     * file while the records of one are read.
     *
     * <p>The schema of the first file is used for all of them. A column that is read has to be in every file,
     * with the same type; otherwise the iteration that gets to such a file throws a
     * {@link dev.hardwood.reader.SchemaIncompatibleException}. Other columns can differ.</p>
     *
     * @param files   The files to read in this order, at least one, which the reader closes
     * @param type    The type of the records
     * @param options Read options, which apply to all files together
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException              if the first file cannot be read, the type cannot be deserialized, or the
     *                                  first file has no column for a property that the type requires
     * @throws IllegalArgumentException if there are no files, or several with an option for a single file
     */
    <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Argument<T> type, ParquetReadOptions options) throws IOException;

    /**
     * Open a file at the given path to read its records.
     *
     * @param path The path to read
     * @param type The type of the records
     * @param <T>  The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(Path path, Class<T> type) throws IOException {
        return reader(InputFile.of(path), Argument.of(type), ParquetReadOptions.defaults());
    }

    /**
     * Open a file at the given path to read its records.
     *
     * @param path    The path to read
     * @param type    The type of the records
     * @param options Per-file read options
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(Path path, Class<T> type, ParquetReadOptions options) throws IOException {
        return reader(InputFile.of(path), Argument.of(type), options);
    }

    /**
     * Open a file at the given path to read its records.
     *
     * @param path The path to read
     * @param type The type of the records
     * @param <T>  The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(Path path, Argument<T> type) throws IOException {
        return reader(InputFile.of(path), type, ParquetReadOptions.defaults());
    }

    /**
     * Open a file at the given path to read its records.
     *
     * @param path    The path to read
     * @param type    The type of the records
     * @param options Per-file read options
     * @param <T>     The type
     * @return The reader, which has to be closed
     * @throws IOException if the file cannot be read, the type cannot be deserialized, or the file has no
     *                     column for a property that the type requires
     */
    default <T> ParquetRecordReader<T> reader(Path path, Argument<T> type, ParquetReadOptions options) throws IOException {
        return reader(InputFile.of(path), type, options);
    }

    /**
     * A mapper that has to be closed, which stops its threads.
     *
     * @since 1.0.0
     */
    interface CloseableParquetMapper extends ParquetMapper, AutoCloseable {

        @Override
        void close();
    }
}
