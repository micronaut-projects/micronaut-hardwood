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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.util.JsonNodeEncoder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;

/**
 * Collects an object or array that is stored as one JSON document, and writes it to its column when it ends.
 */
@Internal
final class DocumentEncoder implements Encoder {

    private final ParquetEncoder column;
    private final Encoder tree;
    // Null inside the document
    private final @Nullable JsonNodeEncoder document;
    private final Set<String> keys = new HashSet<>();

    private DocumentEncoder(ParquetEncoder column, Encoder tree, @Nullable JsonNodeEncoder document) {
        this.column = column;
        this.tree = tree;
        this.document = document;
    }

    /**
     * @param column   The encoder that is at the column
     * @param document An encoder for a new tree
     * @param type     The type of the object
     * @return An encoder for its fields
     * @throws IOException if it is nested too deep
     */
    static Encoder object(ParquetEncoder column, JsonNodeEncoder document, Argument<?> type) throws IOException {
        return new DocumentEncoder(column, document.encodeObject(type), document);
    }

    /**
     * @param column   The encoder that is at the column
     * @param document An encoder for a new tree
     * @param type     The type of the array
     * @return An encoder for its elements
     * @throws IOException if it is nested too deep
     */
    static Encoder array(ParquetEncoder column, JsonNodeEncoder document, Argument<?> type) throws IOException {
        return new DocumentEncoder(column, document.encodeArray(type), document);
    }

    @Override
    public Encoder encodeObject(Argument<?> type) throws IOException {
        return new DocumentEncoder(column, tree.encodeObject(type), null);
    }

    @Override
    public Encoder encodeArray(Argument<?> type) throws IOException {
        return new DocumentEncoder(column, tree.encodeArray(type), null);
    }

    @Override
    public void finishStructure() throws IOException {
        tree.finishStructure();
        if (document != null) {
            column.encodeDocument(document.getCompletedValue());
        }
    }

    @Override
    public void encodeKey(String key) throws IOException {
        // The tree would only keep the last value, such as of a map with the keys 1 and "1"
        if (!keys.add(key)) {
            throw new SerdeException("Cannot write the key [" + key + "] twice to the column [" + currentPath() + "]");
        }
        tree.encodeKey(key);
    }

    @Override
    public void encodeString(String value) throws IOException {
        tree.encodeString(value);
    }

    @Override
    public void encodeBoolean(boolean value) throws IOException {
        tree.encodeBoolean(value);
    }

    @Override
    public void encodeByte(byte value) throws IOException {
        tree.encodeInt(value);
    }

    @Override
    public void encodeShort(short value) throws IOException {
        tree.encodeInt(value);
    }

    @Override
    public void encodeChar(char value) throws IOException {
        // The tree would hold its number
        tree.encodeString(String.valueOf(value));
    }

    @Override
    public void encodeInt(int value) throws IOException {
        tree.encodeInt(value);
    }

    @Override
    public void encodeLong(long value) throws IOException {
        tree.encodeLong(value);
    }

    @Override
    public void encodeFloat(float value) throws IOException {
        tree.encodeFloat(value);
    }

    @Override
    public void encodeDouble(double value) throws IOException {
        tree.encodeDouble(value);
    }

    @Override
    public void encodeBigInteger(BigInteger value) throws IOException {
        tree.encodeBigInteger(value);
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) throws IOException {
        tree.encodeBigDecimal(value);
    }

    @Override
    public void encodeBinary(byte[] value) throws IOException {
        tree.encodeBinary(value);
    }

    @Override
    public void encodeNull() throws IOException {
        tree.encodeNull();
    }

    @Override
    public String currentPath() {
        return column.currentPath();
    }
}
