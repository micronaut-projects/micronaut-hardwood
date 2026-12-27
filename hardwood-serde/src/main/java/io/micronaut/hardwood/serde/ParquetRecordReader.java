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

import java.io.Closeable;
import java.io.IOException;
import java.util.Iterator;
import java.util.stream.Stream;

/**
 * Reads the records of a Parquet file one by one. It is not thread safe.
 *
 * <p>Every iteration starts with the first record. Closing the reader ends all of them. An iteration
 * throws an {@link java.io.UncheckedIOException} if a record cannot be read, and can go on with the next one.</p>
 *
 * @param <T> The type of the records
 * @since 1.0.0
 */
public interface ParquetRecordReader<T> extends Iterable<T>, Closeable {

    /**
     * Iterate over the records.
     *
     * @return The records in the order of the file
     * @throws IllegalStateException if the reader is closed
     */
    @Override
    Iterator<T> iterator();

    /**
     * Stream the records. Closing the stream releases the rows it has not read, but does not close the
     * reader. This is only needed to read many streams of one reader that do not get to the end.
     *
     * @return The records in the order of the file
     * @throws IllegalStateException if the reader is closed
     */
    Stream<T> stream();

    @Override
    void close() throws IOException;
}
