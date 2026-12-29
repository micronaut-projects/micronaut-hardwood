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
import io.micronaut.core.convert.ConversionService;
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
import java.util.Base64;

/**
 * Reads values from the tree of a document. The decoder of Micronaut Serialization for a tree cuts off a number
 * that is too large for the type it is read as, which this one refuses, as {@link ParquetDecoder} does. A number
 * may be rounded to a floating-point number, but not to zero or infinity.
 */
@Internal
final class DocumentDecoder extends DelegatingDecoder {

    private static final int MAX_ZEROS = 10_000;
    private static final String A_BIG_INTEGER = "a BigInteger";
    private static final String A_CHAR = "a char";

    private final Decoder tree;
    private final String path;
    private final boolean variant;
    private final ConversionService conversionService;
    private final @Nullable DistinctKeys keys;

    /**
     * @param tree              The decoder for the tree
     * @param path              The column, for error messages
     * @param variant           Whether it is the tree of a variant
     * @param conversionService Converts the keys of maps
     */
    DocumentDecoder(Decoder tree, String path, boolean variant, ConversionService conversionService) {
        this(tree, path, variant, conversionService, null);
    }

    private DocumentDecoder(Decoder tree, String path, boolean variant, ConversionService conversionService, @Nullable DistinctKeys keys) {
        this.tree = tree;
        this.path = path;
        this.variant = variant;
        this.conversionService = conversionService;
        this.keys = keys;
    }

    @Override
    protected Decoder delegate() {
        return tree;
    }

    @Override
    public Decoder decodeObject(Argument<?> type) throws IOException {
        DistinctKeys distinctKeys = DistinctKeys.of(conversionService, type, "the column [" + path + "]");
        return new DocumentDecoder(tree.decodeObject(type), path, variant, conversionService, distinctKeys);
    }

    @Override
    public @Nullable String decodeKey() throws IOException {
        String key = tree.decodeKey();
        if (key != null && keys != null) {
            keys.add(key);
        }
        return key;
    }

    @Override
    public Decoder decodeObject() throws IOException {
        return decodeObject(Argument.OBJECT_ARGUMENT);
    }

    @Override
    public Decoder decodeArray(Argument<?> type) throws IOException {
        return new DocumentDecoder(tree.decodeArray(type), path, variant, conversionService);
    }

    @Override
    public Decoder decodeArray() throws IOException {
        return decodeArray(Argument.OBJECT_ARGUMENT);
    }

    @Override
    public Decoder decodeBuffer() throws IOException {
        return new DocumentDecoder(tree.decodeBuffer(), path, variant, conversionService);
    }

    @Override
    public byte decodeByte() throws IOException {
        return toByte(decodeNumber());
    }

    private byte toByte(Number number) throws IOException {
        return (byte) toInteger(number, Byte.MIN_VALUE, Byte.MAX_VALUE, "a byte");
    }

    @Override
    public @Nullable Byte decodeByteNullable() throws IOException {
        return decodeNull() ? null : decodeByte();
    }

    @Override
    public short decodeShort() throws IOException {
        return (short) toInteger(decodeNumber(), Short.MIN_VALUE, Short.MAX_VALUE, "a short");
    }

    @Override
    public @Nullable Short decodeShortNullable() throws IOException {
        return decodeNull() ? null : decodeShort();
    }

    @Override
    public char decodeChar() throws IOException {
        JsonNode node = decodeValue(A_CHAR);
        if (!node.isString()) {
            return (char) toInteger(requireNumber(node), Character.MIN_VALUE, Character.MAX_VALUE, A_CHAR);
        }
        String text = node.getStringValue();
        if (text.length() != 1) {
            throw createDeserializationException("Cannot read a char from text of the length " + text.length(), null);
        }
        return text.charAt(0);
    }

    @Override
    public @Nullable Character decodeCharNullable() throws IOException {
        return decodeNull() ? null : decodeChar();
    }

    @Override
    public int decodeInt() throws IOException {
        return (int) toInteger(decodeNumber(), Integer.MIN_VALUE, Integer.MAX_VALUE, "an int");
    }

    @Override
    public @Nullable Integer decodeIntNullable() throws IOException {
        return decodeNull() ? null : decodeInt();
    }

    @Override
    public long decodeLong() throws IOException {
        return toInteger(decodeNumber(), Long.MIN_VALUE, Long.MAX_VALUE, "a long");
    }

    @Override
    public @Nullable Long decodeLongNullable() throws IOException {
        return decodeNull() ? null : decodeLong();
    }

    @Override
    public float decodeFloat() throws IOException {
        Number number = decodeNumber();
        float value = number.floatValue();
        if (isLost(number, value)) {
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
        if (isLost(number, value)) {
            throw outOfRange(number, "a double");
        }
        return value;
    }

    @Override
    public @Nullable Double decodeDoubleNullable() throws IOException {
        return decodeNull() ? null : decodeDouble();
    }

    private static boolean isLost(Number number, double value) {
        if (Double.isInfinite(value)) {
            // A variant can have an infinite number
            return !(number instanceof Double || number instanceof Float) || Double.isFinite(number.doubleValue());
        }
        return value == 0 && new BigDecimal(number.toString()).signum() != 0;
    }

    @Override
    public byte[] decodeBinary() throws IOException {
        JsonNode node = tree.decodeNode();
        if (node.isString()) {
            try {
                return Base64.getDecoder().decode(node.getStringValue());
            } catch (IllegalArgumentException e) {
                throw createDeserializationException("Not Base64: " + e.getMessage(), null);
            }
        }
        if (!node.isArray()) {
            throw createDeserializationException("Not binary data, which is a text in Base64 or an array of bytes", null);
        }
        byte[] bytes = new byte[node.size()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = toByte(requireNumber(node.get(i)));
        }
        return bytes;
    }

    @Override
    public byte @Nullable [] decodeBinaryNullable() throws IOException {
        return decodeNull() ? null : decodeBinary();
    }

    @Override
    public BigInteger decodeBigInteger() throws IOException {
        Number number = decodeNumber();
        if (number instanceof BigInteger integer) {
            return integer;
        }
        try {
            BigDecimal value = exact(number);
            // A few characters are enough for a number with billions of digits
            if (value.scale() >= -MAX_ZEROS) {
                return value.toBigIntegerExact();
            }
        } catch (ArithmeticException | NumberFormatException e) {
            // A fraction or not a number
        }
        throw outOfRange(number, A_BIG_INTEGER);
    }

    @Override
    public @Nullable BigInteger decodeBigIntegerNullable() throws IOException {
        return decodeNull() ? null : decodeBigInteger();
    }

    @Override
    public BigDecimal decodeBigDecimal() throws IOException {
        Number number = decodeNumber();
        try {
            return exact(number);
        } catch (NumberFormatException e) {
            throw outOfRange(number, "a BigDecimal");
        }
    }

    @Override
    public @Nullable BigDecimal decodeBigDecimalNullable() throws IOException {
        return decodeNull() ? null : decodeBigDecimal();
    }

    /**
     * A floating-point number of a variant has a binary value, which its text can round. One of a JSON document has
     * the digits of the document.
     */
    @SuppressWarnings("java:S2111") // BigDecimal.valueOf takes the text of the number, which is the rounded one
    private BigDecimal exact(Number number) {
        return variant && (number instanceof Double || number instanceof Float)
            ? new BigDecimal(number.doubleValue())
            : new BigDecimal(number.toString());
    }

    @Override
    public Number decodeNumber() throws IOException {
        return requireNumber(decodeValue("a number"));
    }

    private JsonNode decodeValue(String target) throws IOException {
        JsonNode node = tree.decodeNode();
        if (node.isNull()) {
            throw NullValueSerdeException.unexpectedToken(target + " in the column [" + path + "]", "NULL");
        }
        return node;
    }

    private Number requireNumber(JsonNode node) throws IOException {
        if (!node.isNumber()) {
            throw createDeserializationException("Not a number", null);
        }
        return node.getNumberValue();
    }

    @Override
    public @Nullable Number decodeNumberNullable() throws IOException {
        return decodeNull() ? null : decodeNumber();
    }

    private long toInteger(Number number, long min, long max, String target) throws IOException {
        long value;
        if (number instanceof Integer || number instanceof Long) {
            value = number.longValue();
        } else {
            try {
                value = exact(number).longValueExact();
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
