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

import dev.hardwood.metadata.FileMetaData;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import io.micronaut.core.annotation.Internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Reads records from the rows of a file.
 *
 * @param <T> The type of the records
 */
@Internal
final class DefaultRecordReader<T> implements ParquetRecordReader<T> {

    private final ParquetFileReader file;
    private final RecordDecoder<T> decoder;
    private final ParquetReadOptions options;
    private boolean closed;

    /**
     * @param file    The file
     * @param decoder The decoder for the schema of the file
     */
    DefaultRecordReader(ParquetFileReader file, RecordDecoder<T> decoder) {
        this(file, decoder, ParquetReadOptions.defaults());
    }

    /**
     * @param file    The file
     * @param decoder The decoder for the schema of the file
     * @param options Per-file read options
     */
    DefaultRecordReader(ParquetFileReader file, RecordDecoder<T> decoder, ParquetReadOptions options) {
        this.file = file;
        this.decoder = decoder;
        this.options = options;
    }

    @Override
    public Iterator<T> iterator() {
        return open();
    }

    @Override
    public Spliterator<T> spliterator() {
        return spliterator(open());
    }

    @Override
    public Stream<T> stream() {
        RecordIterator records = open();
        return StreamSupport.stream(spliterator(records), false).onClose(records::finish);
    }

    private static <T> Spliterator<T> spliterator(Iterator<T> records) {
        return Spliterators.spliteratorUnknownSize(records, Spliterator.ORDERED);
    }

    @Override
    public FileMetaData metadata() {
        return file.getFileMetaData();
    }

    @Override
    public FileMetaData metadata(int index) throws IOException {
        return file.getFileMetaData(index);
    }

    @Override
    public int fileCount() {
        return file.getFileCount();
    }

    private RecordIterator open() {
        requireOpen();
        try {
            ParquetFileReader.RowReaderBuilder builder = file.buildRowReader().projection(decoder.projection());
            if (options.filter() != null) {
                builder.filter(options.filter());
            }
            if (options.rowGroupFilter() != null) {
                builder.filter(options.rowGroupFilter());
            }
            if (options.skip() != null) {
                builder.skip(options.skip());
            }
            Long limit = options.limit();
            if (limit != null) {
                // Hardwood takes no limit of zero. With one it still checks the filters, but does not read much
                builder.head(Math.max(limit, 1));
            }
            if (options.tail() != null) {
                builder.tail(options.tail());
            }
            RecordIterator records = new RecordIterator(builder.build());
            if (limit != null && limit == 0) {
                records.finish();
            }
            return records;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        // This closes the rows of iterations that did not get to the end too
        file.close();
    }

    /**
     * Hardwood still returns the rows that it had decoded before it was closed. An iteration would end after
     * them as if there were no more.
     */
    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("The reader is closed");
        }
    }

    /**
     * Closes the rows after the last one, or when it is told that no more are needed.
     */
    private final class RecordIterator implements Iterator<T> {
        private final RowReader rows;
        private boolean finished;

        RecordIterator(RowReader rows) {
            this.rows = rows;
        }

        @Override
        public boolean hasNext() {
            if (finished) {
                return false;
            }
            requireOpen();
            try {
                if (rows.hasNext()) {
                    return true;
                }
            } catch (IOException e) {
                try {
                    finish();
                } catch (UncheckedIOException suppressed) {
                    e.addSuppressed(suppressed.getCause());
                }
                throw new UncheckedIOException(e);
            }
            finish();
            return false;
        }

        void finish() {
            finished = true;
            try {
                rows.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException("The file has no more records");
            }
            try {
                rows.next();
                return decoder.read(rows);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
