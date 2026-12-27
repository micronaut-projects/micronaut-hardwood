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

import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.RowWriteResult;
import dev.hardwood.writer.RowWriter;
import io.micronaut.core.annotation.Internal;

import java.io.IOException;
import java.util.Iterator;
import java.util.stream.Stream;

/**
 * Writes records to the rows of a file.
 *
 * @param file    The file
 * @param encoder The encoder for the schema of the file
 * @param <T>     The type of the records
 */
@Internal
record DefaultRecordWriter<T>(ParquetFileWriter file, RecordEncoder<T> encoder) implements ParquetRecordWriter<T> {

    @Override
    public void write(T instance) throws IOException {
        encoder.write(file.rowWriter(), instance);
    }

    @Override
    public RowWriteResult tryWrite(T instance) throws IOException {
        return encoder.tryWrite(file.rowWriter(), instance);
    }

    @Override
    public void writeAll(Iterable<? extends T> records) throws IOException {
        writeIterator(records.iterator());
    }

    @Override
    public void writeAll(Stream<? extends T> records) throws IOException {
        RowWriter rows = file.rowWriter();
        try {
            Iterator<? extends T> iterator = records.iterator();
            while (iterator.hasNext()) {
                encoder.write(rows, iterator.next());
            }
        } catch (Throwable e) {
            abortSuppressing(e);
            throw e;
        }
    }

    private void writeIterator(Iterator<? extends T> iterator) throws IOException {
        RowWriter rows = file.rowWriter();
        try {
            while (iterator.hasNext()) {
                encoder.write(rows, iterator.next());
            }
        } catch (Throwable e) {
            abortSuppressing(e);
            throw e;
        }
    }

    private void abortSuppressing(Throwable failure) {
        try {
            file.abort();
        } catch (IOException suppressed) {
            failure.addSuppressed(suppressed);
        }
    }

    @Override
    public void abort() throws IOException {
        file.abort();
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
