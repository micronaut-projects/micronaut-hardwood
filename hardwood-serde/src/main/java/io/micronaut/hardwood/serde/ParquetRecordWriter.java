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

import dev.hardwood.writer.RowWriteResult;

import java.io.Closeable;
import java.io.IOException;
import java.util.stream.Stream;

/**
 * Writes the records of a Parquet file. It is not thread safe.
 *
 * <p>The file appears when the writer is closed. If a record could not be written, closing the writer
 * discards the file instead. The writer does not see a failure of the code that produces the records:
 * call {@link #abort()} for it, or leave it to {@link #writeAll(Iterable)}. Otherwise closing the writer
 * completes a file with only some of the records.</p>
 *
 * @param <T> The type of the records
 * @since 1.0.0
 */
public interface ParquetRecordWriter<T> extends Closeable {

    /**
     * Write a record. If this fails, so does the file.
     *
     * @param instance The record
     * @throws IOException              if the record cannot be serialized or the file cannot be written
     * @throws IllegalArgumentException if a column cannot hold a value of the record
     * @throws IllegalStateException    if the writer is closed or has failed
     */
    void write(T instance) throws IOException;

    /**
     * Write a record unless a column cannot hold one of its values. Such a record is left out of the file,
     * which can still be written. Any other failure is one of the file too, as for {@link #write(Object)}.
     *
     * @param instance The record
     * @return Whether the record is written, and if it is not, the column and the reason
     * @throws IOException           if the record cannot be serialized or the file cannot be written
     * @throws IllegalStateException if the writer is closed or has failed
     */
    RowWriteResult tryWrite(T instance) throws IOException;

    /**
     * Write records. If one cannot be written or the iteration fails, the file is discarded.
     *
     * @param records The records
     * @throws IOException              if a record cannot be serialized or the file cannot be written
     * @throws IllegalArgumentException if a column cannot hold a value of a record
     * @throws IllegalStateException    if the writer is closed, or has failed and there is a record to write
     */
    void writeAll(Iterable<? extends T> records) throws IOException;

    /**
     * Write records. If one cannot be written or the stream fails, the file is discarded. The stream is
     * consumed but not closed.
     *
     * @param records The records
     * @throws IOException              if a record cannot be serialized or the file cannot be written
     * @throws IllegalArgumentException if a column cannot hold a value of a record
     * @throws IllegalStateException    if the writer is closed, or has failed and there is a record to write
     */
    default void writeAll(Stream<? extends T> records) throws IOException {
        // A stream that cannot be used fails when it is iterated, which discards the file
        Iterable<T> iterable = () -> {
            java.util.Iterator<? extends T> iterator = records.iterator();
            return new java.util.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public T next() {
                    return iterator.next();
                }
            };
        };
        writeAll(iterable);
    }

    /**
     * Discard the file and close the writer. This does nothing once the writer is closed.
     *
     * @throws IOException if what was written cannot be removed
     */
    void abort() throws IOException;

    /**
     * Complete the file, or discard it if a record could not be written.
     *
     * @throws IOException if the file cannot be written
     */
    @Override
    void close() throws IOException;
}
