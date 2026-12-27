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
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.DelegatingDecoder;
import io.micronaut.serde.exceptions.NullValueSerdeException;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Reads values from the tree of a document. The decoder of Micronaut Serialization for a tree cuts off a number
 * that is too large for the type it is read as, which this one refuses, as {@link ParquetDecoder} does.
 */
@Internal
final class DocumentDecoder extends DelegatingDecoder {

    private static final int MAX_ZEROS = 10_000;
    private static final String A_BIG_INTEGER = "a BigInteger";

    private final Decoder tree;
    private final String path;

    /**
     * @param tree The decoder for the tree
     * @param path The column, for error messages
     */
    DocumentDecoder(Decoder tree, String path) {
        this.tree = tree;
        this.path = path;
    }

    @Override
    protected Decoder delegate() {
        return tree;
    }

    @Override
    public Decoder decodeObject(Argument<?> type) throws IOException {
        return new DocumentDecoder(tree.decodeObject(type), path);
    }

    @Override
    public Decoder decodeObject() throws IOException {
        return decodeObject(Argument.OBJECT_ARGUMENT);
    }

    @Override
    public Decoder decodeArray(Argument<?> type) throws IOException {
        return new DocumentDecoder(tree.decodeArray(type), path);
    }

    @Override
    public Decoder decodeArray() throws IOException {
        return decodeArray(Argument.OBJECT_ARGUMENT);
    }

    @Override
    public Decoder decodeBuffer() throws IOException {
        return new DocumentDecoder(tree.decodeBuffer(), path);
    }

    @Override
    public byte decodeByte() throws IOException {
        return (byte) decodeInteger(Byte.MIN_VALUE, Byte.MAX_VALUE, "a byte");
    }

    @Override
    public @Nullable Byte decodeByteNullable() throws IOException {
        return decodeNull() ? null : decodeByte();
    }

    @Override
    public short decodeShort() throws IOException {
        return (short) decodeInteger(Short.MIN_VALUE, Short.MAX_VALUE, "a short");
    }

    @Override
    public @Nullable Short decodeShortNullable() throws IOException {
        return decodeNull() ? null : decodeShort();
    }

    @Override
    public int decodeInt() throws IOException {
        return (int) decodeInteger(Integer.MIN_VALUE, Integer.MAX_VALUE, "an int");
    }

    @Override
    public @Nullable Integer decodeIntNullable() throws IOException {
        return decodeNull() ? null : decodeInt();
    }

    @Override
    public long decodeLong() throws IOException {
        return decodeInteger(Long.MIN_VALUE, Long.MAX_VALUE, "a long");
    }

    @Override
    public @Nullable Long decodeLongNullable() throws IOException {
        return decodeNull() ? null : decodeLong();
    }

    @Override
    public float decodeFloat() throws IOException {
        Number number = decodeNumber();
        float value = number.floatValue();
        if (Float.isInfinite(value)) {
            throw outOfRange(number, "a float");
        }
        return value;
    }

    @Override
    public @Nullable Float decodeFloatNullable() throws IOException {
        return decodeNull() ? null : decodeFloat();
    }

    @Override
    public double decodeDouble() throws IOException {
        Number number = decodeNumber();
        double value = number.doubleValue();
        if (Double.isInfinite(value)) {
            throw outOfRange(number, "a double");
        }
        return value;
    }

    @Override
    public @Nullable Double decodeDoubleNullable() throws IOException {
        return decodeNull() ? null : decodeDouble();
    }

    @Override
    public BigInteger decodeBigInteger() throws IOException {
        Number number = decodeNumber();
        if (number instanceof BigInteger integer) {
            return integer;
        }
        BigDecimal value = new BigDecimal(number.toString());
        // A few characters are enough for a number with billions of digits
        if (value.scale() < -MAX_ZEROS) {
            throw outOfRange(number, A_BIG_INTEGER);
        }
        try {
            return value.toBigIntegerExact();
        } catch (ArithmeticException e) {
            throw outOfRange(number, A_BIG_INTEGER);
        }
    }

    @Override
    public @Nullable BigInteger decodeBigIntegerNullable() throws IOException {
        return decodeNull() ? null : decodeBigInteger();
    }

    @Override
    public Number decodeNumber() throws IOException {
        JsonNode node = tree.decodeNode();
        if (node.isNull()) {
            throw NullValueSerdeException.unexpectedToken("a number in the column [" + path + "]", "NULL");
        }
        if (!node.isNumber()) {
            throw createDeserializationException("Not a number", null);
        }
        return node.getNumberValue();
    }

    @Override
    public @Nullable Number decodeNumberNullable() throws IOException {
        return decodeNull() ? null : decodeNumber();
    }

    private long decodeInteger(long min, long max, String target) throws IOException {
        Number number = decodeNumber();
        long value;
        if (number instanceof Integer || number instanceof Long) {
            value = number.longValue();
        } else {
            try {
                value = new BigDecimal(number.toString()).longValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                // A fraction, too large, or not a number
                throw outOfRange(number, target);
            }
        }
        if (value < min || value > max) {
            throw outOfRange(number, target);
        }
        return value;
    }

    private IOException outOfRange(Number number, String target) {
        return createDeserializationException("Cannot read the number " + number + " as " + target, null);
    }

    @Override
    public IOException createDeserializationException(String message, @Nullable Object invalidValue) {
        return new SerdeException(message + ", in the column [" + path + "]");
    }
}
