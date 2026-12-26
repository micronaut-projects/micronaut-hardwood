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

import dev.hardwood.schema.SchemaNode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.DelegatingDecoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareDecoder;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Finds out which columns of a file a deserializer reads, by offering it the names of the columns before
 * the first row is read. Only the deserializer knows, because names, aliases and properties that take any
 * name all have a say in it.
 *
 * <p>The deserializer runs without a record until it has seen every name. That can call the constructor of
 * a bean that is filled through its setters, but not one that takes the values.</p>
 */
@Internal
final class ColumnProbe extends DelegatingDecoder implements KeysAwareDecoder {

    private final List<String> columns;
    private @Nullable Iterator<String> unknown;
    private @Nullable Keys keys;
    private @Nullable String offered;
    private boolean finished;

    private ColumnProbe(SchemaNode.GroupNode file) {
        this.columns = file.children().stream().map(SchemaNode::name).toList();
    }

    /**
     * The names that a deserializer looks for.
     *
     * @param file         The columns of the file
     * @param deserializer The deserializer
     * @param context      The context for the deserializer
     * @param type         The type
     * @param <T>          The type
     * @return The names, or null if it needs every column of the file
     */
    static <T> @Nullable Keys probe(SchemaNode.GroupNode file, Deserializer<T> deserializer, Deserializer.DecoderContext context, Argument<? super T> type) {
        ColumnProbe probe = new ColumnProbe(file);
        try {
            deserializer.deserialize(probe, context, type);
        } catch (IOException | RuntimeException e) {
            // Expected, because there is no record. A failure that is not from here shows again when
            // the first record is read.
        }
        return probe.finished ? probe.keys : null;
    }

    @Override
    public Decoder decodeObject(Argument<?> type) {
        return this;
    }

    @Override
    public int decodeKey(Keys keys) throws IOException {
        if (unknown == null) {
            this.keys = keys;
            Set<String> names = Set.copyOf(Arrays.asList(ColumnNode.Struct.names(keys)));
            unknown = columns.stream().filter(column -> !names.contains(column)).iterator();
        } else if (keys != this.keys || offered != null) {
            throw new ProbeException();
        }
        if (unknown.hasNext()) {
            offered = unknown.next();
            return MATCH_UNKNOWN_NAME;
        }
        finished = true;
        throw new ProbeException();
    }

    @Override
    public @Nullable String decodeKey() throws IOException {
        if (offered == null) {
            throw new ProbeException();
        }
        return offered;
    }

    @Override
    public void skipValue() throws IOException {
        if (offered == null) {
            throw new ProbeException();
        }
        offered = null;
    }

    @Override
    protected Decoder delegate() throws IOException {
        // It reads the value of a column that is not one of its properties
        throw new ProbeException();
    }

    @Override
    public void finishStructure(boolean consumeLeftElements) {
        // Called when the deserializer closes what it opened
    }

    @Override
    public void finishStructure() {
        // See above
    }

    @Override
    public void close() {
        // See above
    }

    @Override
    public IOException createDeserializationException(String message, @Nullable Object invalidValue) {
        return new SerdeException(message);
    }

    /**
     * Ends the deserialization.
     */
    private static final class ProbeException extends IOException {
        private static final long serialVersionUID = 1L;

        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }
}
