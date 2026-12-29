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

import dev.hardwood.row.PqVariant;
import dev.hardwood.row.PqVariantArray;
import dev.hardwood.row.PqVariantObject;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.jackson.core.tree.JsonNodeTreeCodec;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.config.CoercionPolicy;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.util.JsonNodeDecoder;
import io.micronaut.serde.support.util.JsonNodeEncoder;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.core.json.JsonFactory;

import java.io.IOException;
import java.io.Serial;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the values of columns that hold a document of any shape, which are {@code JSON} and {@code VARIANT},
 * into trees and back.
 *
 * <p>The text is not parsed with the application's {@code JsonMapper}, because it reads a number with a fraction
 * as a double, which has fewer digits than a {@link BigDecimal} can have.</p>
 */
@Internal
final class Documents {

    /**
     * The text is in memory as a whole, and its nesting has the limit of the configuration, so only the limit for
     * the digits of a number is left.
     */
    private static final JsonFactory JSON = JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder()
            .maxNestingDepth(Integer.MAX_VALUE).maxNameLength(Integer.MAX_VALUE).maxStringLength(Integer.MAX_VALUE).build())
        .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(Integer.MAX_VALUE).build())
        .build();
    private static final int MAX_DIGITS = JSON.streamReadConstraints().getMaxNumberLength();

    private final ConversionService conversionService;
    private final LimitingStream.RemainingLimits limits;
    private final int maxDepth;

    Documents(SerdeConfiguration configuration, ConversionService conversionService) {
        this.conversionService = conversionService;
        this.limits = LimitingStream.limitsFromConfiguration(configuration);
        this.maxDepth = configuration.getMaximumNestingDepth();
    }

    /**
     * @param text A JSON document
     * @param path The column, for error messages
     * @return Its tree
     * @throws SerdeException if the text is not valid or nested too deep
     */
    JsonNode parse(String text, String path) throws SerdeException {
        try (JsonParser parser = JSON.createParser(ObjectReadContext.empty(), text)) {
            JsonNode tree = parser.nextToken() == null ? null : read(parser, 0);
            if (tree != null && parser.nextToken() == null) {
                return tree;
            }
        } catch (JacksonException e) {
            throw invalid(path, e);
        }
        throw invalid(path, null);
    }

    private static SerdeException invalid(String path, @Nullable JacksonException cause) {
        return new SerdeException("The column [" + path + "] has a value that is not one valid JSON document", cause);
    }

    private JsonNode read(JsonParser parser, int depth) throws SerdeException {
        requireDepth(depth);
        return switch (parser.currentToken()) {
            case START_OBJECT -> {
                Map<String, JsonNode> fields = new LinkedHashMap<>();
                while (parser.nextToken() != JsonToken.END_OBJECT) {
                    String name = parser.currentName();
                    parser.nextToken();
                    fields.put(name, read(parser, depth + 1));
                }
                yield JsonNode.createObjectNode(fields);
            }
            case START_ARRAY -> {
                List<JsonNode> elements = new ArrayList<>();
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    elements.add(read(parser, depth + 1));
                }
                yield JsonNode.createArrayNode(elements);
            }
            case VALUE_TRUE -> JsonNode.createBooleanNode(true);
            case VALUE_FALSE -> JsonNode.createBooleanNode(false);
            case VALUE_NULL -> JsonNode.nullNode();
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> JsonNode.from(number(parser));
            default -> JsonNode.createStringNode(parser.getString());
        };
    }

    /**
     * A number with a fraction is a double, as with any other JSON, unless a double does not have all its digits.
     */
    private static Number number(JsonParser parser) {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            Number integer = parser.getNumberValue();
            return integer.equals(0) && isNegative(parser) ? new NegativeZero(BigInteger.ZERO, 0) : integer;
        }
        double number = parser.getDoubleValue();
        BigDecimal exact = parser.getDecimalValue();
        if (Double.isFinite(number)) {
            BigDecimal digits = new BigDecimal(Double.toString(number));
            if (digits.scale() == exact.scale() && digits.compareTo(exact) == 0) {
                return number;
            }
        }
        return exact.signum() == 0 && isNegative(parser) ? new NegativeZero(exact.unscaledValue(), exact.scale()) : exact;
    }

    private static boolean isNegative(JsonParser parser) {
        return parser.getString().startsWith("-");
    }

    /**
     * @param tree A tree
     * @param path The column, for error messages
     * @return Its JSON document
     * @throws IOException if it cannot be written, or could not be read again
     */
    String write(JsonNode tree, String path) throws IOException {
        requireValid(tree, path, 0);
        StringWriter text = new StringWriter();
        try (JsonGenerator generator = JSON.createGenerator(ObjectWriteContext.empty(), text)) {
            JsonNodeTreeCodec.getInstance().writeTree(generator, tree);
        } catch (JacksonException e) {
            throw new SerdeException("Cannot write a JSON document: " + e.getOriginalMessage(), e);
        }
        return text.toString();
    }

    private void requireValid(JsonNode tree, String path, int depth) throws SerdeException {
        requireDepth(depth);
        if (tree.isNumber()) {
            requireValid(tree.getNumberValue(), path);
        } else if (tree.isContainerNode()) {
            for (JsonNode value : tree.values()) {
                requireValid(value, path, depth + 1);
            }
        }
    }

    private static void requireValid(Number number, String path) throws SerdeException {
        // Jackson would write these numbers as text
        if ((number instanceof Double || number instanceof Float) && !Double.isFinite(number.doubleValue())) {
            throw new SerdeException("Cannot write " + number + " to the column [" + path + "], because JSON has no such number");
        }
        if (number instanceof BigInteger || number instanceof BigDecimal) {
            String text = number.toString();
            if (text.length() > MAX_DIGITS && text.chars().filter(Character::isDigit).count() > MAX_DIGITS) {
                throw new SerdeException("Cannot write a number with more than " + MAX_DIGITS + " digits to the column [" + path + "], because it could not be read again");
            }
        }
    }

    private void requireDepth(int depth) throws SerdeException {
        if (depth > maxDepth) {
            throw new SerdeException("Maximum nesting depth of " + maxDepth + " exceeded");
        }
    }

    /**
     * @return An encoder that makes a tree of what it is given
     */
    JsonNodeEncoder encoder() {
        return JsonNodeEncoder.create(limits);
    }

    /**
     * @param tree A tree
     * @param path The column, for error messages
     * @param variant Whether it is the tree of a variant
     * @return A decoder for it
     */
    Decoder decoder(JsonNode tree, String path, boolean variant) {
        return new DocumentDecoder(JsonNodeDecoder.create(tree, limits, CoercionPolicy.STRICT), path, variant, conversionService);
    }

    /**
     * The tree of a variant. JSON has no dates, times, UUIDs or binary data, so these become the same text as in
     * a JSON document.
     *
     * @param variant The variant
     * @return Its tree
     * @throws SerdeException if it is nested too deep
     */
    JsonNode tree(PqVariant variant) throws SerdeException {
        return tree(variant, 0);
    }

    private JsonNode tree(PqVariant variant, int depth) throws SerdeException {
        requireDepth(depth);
        return switch (variant.type()) {
            case NULL -> JsonNode.nullNode();
            case BOOLEAN_TRUE, BOOLEAN_FALSE -> JsonNode.createBooleanNode(variant.asBoolean());
            case INT8, INT16, INT32 -> JsonNode.createNumberNode(variant.asInt());
            case INT64 -> JsonNode.createNumberNode(variant.asLong());
            case FLOAT -> JsonNode.createNumberNode(variant.asFloat());
            case DOUBLE -> JsonNode.createNumberNode(variant.asDouble());
            case DECIMAL4, DECIMAL8, DECIMAL16 -> JsonNode.createNumberNode(variant.asDecimal());
            case STRING -> JsonNode.createStringNode(variant.asString());
            case DATE -> JsonNode.createStringNode(variant.asDate().toString());
            case TIME_NTZ -> JsonNode.createStringNode(variant.asTime().toString());
            case TIMESTAMP, TIMESTAMP_NANOS -> JsonNode.createStringNode(variant.asTimestamp().toString());
            case TIMESTAMP_NTZ, TIMESTAMP_NTZ_NANOS -> JsonNode.createStringNode(variant.asLocalTimestamp().toString());
            case UUID -> JsonNode.createStringNode(variant.asUuid().toString());
            case BINARY -> JsonNode.createStringNode(Base64.getEncoder().encodeToString(variant.asBinary()));
            case OBJECT -> {
                PqVariantObject object = variant.asObject();
                Map<String, JsonNode> fields = CollectionUtils.newLinkedHashMap(object.getFieldCount());
                for (int i = 0; i < object.getFieldCount(); i++) {
                    String name = object.getFieldName(i);
                    fields.put(name, tree(object.getVariant(name), depth + 1));
                }
                yield JsonNode.createObjectNode(fields);
            }
            case ARRAY -> {
                PqVariantArray array = variant.asArray();
                List<JsonNode> elements = new ArrayList<>(array.size());
                for (PqVariant element : array) {
                    elements.add(tree(element, depth + 1));
                }
                yield JsonNode.createArrayNode(elements);
            }
        };
    }

    /**
     * A zero with a minus and digits, such as {@code -0.00}. A double does not keep the digits, and another decimal
     * not the minus.
     */
    private static final class NegativeZero extends BigDecimal {

        @Serial
        private static final long serialVersionUID = 1L;

        NegativeZero(BigInteger zero, int scale) {
            super(zero, scale);
        }

        @Override
        public float floatValue() {
            return -0f;
        }

        @Override
        public double doubleValue() {
            return -0d;
        }

        @Override
        public String toString() {
            return "-" + super.toString();
        }
    }
}
