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

import com.fasterxml.jackson.annotation.JsonValue;
import dev.hardwood.InputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.row.PqFile;
import dev.hardwood.schema.FileSchema;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetLogicalType;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Columns whose type the Java type does not say: documents, shapes, half precision and file references.
 */
class LogicalTypeTest {

    // POINT (1 2) as Well-Known Binary
    private static final byte[] POINT = {1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xf0, 0x3f, 0, 0, 0, 0, 0, 0, 0, 0x40};

    private static ApplicationContext context;

    @BeforeAll
    static void start() {
        // Settings for JSON, which must not change what is in a column
        context = ApplicationContext.run(Map.of(
            "micronaut.serde.serialization.inclusion", "NON_EMPTY",
            "micronaut.serde.date-format", "yyyy",
            "micronaut.serde.write-binary-as-array", true,
            "jackson.serialization-inclusion", "NON_EMPTY"));
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    @Test
    void treesAreDocuments() throws IOException {
        JsonNode tree = JsonNode.createObjectNode(Map.of("a", JsonNode.createArrayNode(List.of(JsonNode.createNumberNode(1), JsonNode.nullNode()))));
        List<Trees> records = List.of(
            new Trees(tree, tree, List.of(JsonNode.createStringNode("x"), JsonNode.createBooleanNode(true)), Map.of("k", JsonNode.createNumberNode(1.5))),
            new Trees(JsonNode.nullNode(), null, List.of(), Map.of()));
        ByteBuffer file = ParquetFixture.encode(context, Trees.class, records);
        assertEquals(records, ParquetFixture.decode(context, Trees.class, file));
        assertEquals(
            List.of(new Texts("{\"a\":[1,null]}", "{\"a\":[1,null]}", List.of("\"x\"", "true"), Map.of("k", "1.5")), new Texts("null", null, List.of(), Map.of())),
            ParquetFixture.decode(context, Texts.class, file));
    }

    @Test
    void anObjectIsStoredAsOneDocument() throws IOException {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("name", "x");
        attributes.put("none", null);
        attributes.put("list", List.of(1, Map.of("deep", true)));
        Event event = new Event(1, attributes, new Details('c', (byte) 1, (short) 2, 3, 4, 0.1f, 0.1, BigInteger.TEN, new BigDecimal("1.50"),
            LocalDate.of(2024, 2, 29), new UUID(1, 2), new byte[] {1, 2}, List.of(), null, new Details.Inner(List.of("a"))), new Code("{\"x\":1}"));
        ByteBuffer file = ParquetFixture.encode(context, Event.class, List.of(event));

        assertEquals("""
            {"name":"x","none":null,"list":[1,{"deep":true}]}""", ParquetFixture.decode(context, EventText.class, file).getFirst().attributes());
        assertEquals("""
            {"letter":"c","tiny":1,"small":2,"number":3,"big":4,"real":0.1,"precise":0.1,"huge":10,"amount":1.50,"day":"2024-02-29",\
            "id":"00000000-0000-0001-0000-000000000002","data":"AQI=","empty":[],"nothing":null,"inner":{"tags":["a"]}}""",
            ParquetFixture.decode(context, EventText.class, file).getFirst().details());

        Event read = ParquetFixture.decode(context, Event.class, file).getFirst();
        assertEquals(attributes, read.attributes());
        assertEquals("{\"x\":1}", read.code().value());
        assertArrayEquals(event.details().data(), read.details().data());
        assertEquals(event.details().withoutData(), read.details().withoutData());
    }

    @Test
    void aTypeThatContainsItselfCanBeADocument() throws IOException {
        Folder folder = new Folder(new Folder.Node("root", List.of(new Folder.Node("leaf", List.of()))));
        assertEquals(List.of(folder), ParquetFixture.decode(context, Folder.class, ParquetFixture.encode(context, Folder.class, List.of(folder))));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"value\":3000000000}  | Cannot read the number 3000000000 as an int",
        "{\"value\":1.5}         | Cannot read the number 1.5 as an int",
        "{\"value\":\"1\"}       | Not a number",
        "[1]                     | Cannot read an object from the column [value] of the type JSON",
        "null                    | Cannot read an object from the column [value] of the type JSON",
        "{\"value\":             | The column [value] has a value that is not one valid JSON document",
        "{\"value\":1} {}        | The column [value] has a value that is not one valid JSON document",
        "''                      | The column [value] has a value that is not one valid JSON document",
        "{\"value\":NaN}         | The column [value] has a value that is not one valid JSON document",
    })
    void aDocumentThatDoesNotFitIsRefused(String document, String message) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json(document)));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Number.class, file));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        assertTrue(e.getMessage().contains("[value]"), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"real\":1e39}           | Cannot read the number 1E+39 as a float",
        "{\"precise\":1e400}       | Cannot read the number 1E+400 as a double",
        "{\"huge\":1e2000000000}   | Cannot read the number 1E+2000000000 as a BigInteger",
        "{\"huge\":1e-100000000}  | Cannot read the number 1E-100000000 as a BigInteger",
        "{\"huge\":0.5}            | Cannot read the number 0.5 as a BigInteger",
        "{\"huge\":1.5}            | Cannot read the number 1.5 as a BigInteger",
        "{\"real\":1e-50}          | Cannot read the number 1E-50 as a float",
        "{\"precise\":1e-400}      | Cannot read the number 1E-400 as a double",
    })
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aNumberInADocumentIsNotReadAsAnother(String document, String message) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json(document)));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Large.class, file));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    @Test
    void largeNumbersInADocument() throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"real\":1e38,\"precise\":1e300,\"huge\":1e30}"), new Json("{}")));
        assertEquals(List.of(new Large(new Large.Value(1e38f, 1e300, BigInteger.TEN.pow(30))), new Large(new Large.Value(null, null, null))),
            ParquetFixture.decode(context, Large.class, file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0e10001", "-0e10001", "0e2000000000", "0e-2000000000"})
    void aZeroInADocumentCanHaveAnyExponent(String zero) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"huge\":" + zero + "}")));
        assertEquals(List.of(new Large(new Large.Value(null, null, BigInteger.ZERO))), ParquetFixture.decode(context, Large.class, file));
    }

    @Test
    void aSmallNumberInADocumentIsRounded() throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"real\":1e-45,\"precise\":-0.0}"), new Json("{\"real\":0.0,\"precise\":0}")));
        assertEquals(List.of(new Large(new Large.Value(Float.MIN_VALUE, -0.0, null)), new Large(new Large.Value(0f, 0.0, null))),
            ParquetFixture.decode(context, Large.class, file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0", "-0.0", "-0.00", "-0E+5", "-0E-400"})
    void aNegativeZeroInADocumentKeepsItsSign(String zero) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"real\":%1$s,\"precise\":%1$s,\"huge\":%1$s}".formatted(zero))));
        assertEquals(List.of(new Large(new Large.Value(-0f, -0d, BigInteger.ZERO))), ParquetFixture.decode(context, Large.class, file));

        ByteBuffer amounts = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"value\":" + zero + "}")));
        assertEquals(List.of(new Amount(new Amount.Value(new BigDecimal(zero), null))), ParquetFixture.decode(context, Amount.class, amounts));
        assertEquals(List.of(new Number(new Number.Value(0))), ParquetFixture.decode(context, Number.class, amounts));

        // The tree has the same number, also when it is written again
        List<Tree> trees = ParquetFixture.decode(context, Tree.class, amounts);
        assertEquals(-0d, trees.getFirst().value().get("value").getDoubleValue());
        ByteBuffer again = ParquetFixture.encode(context, AnyTree.class, List.of(new AnyTree(trees.getFirst().value())));
        assertEquals("{\"value\":" + zero + "}", ParquetFixture.decode(context, Json.class, again).getFirst().value());
    }

    @Test
    void aCharInADocumentIsTextOrItsNumber() throws IOException {
        List<Json> documents = List.of(new Json("{\"letter\":\"c\",\"optional\":99}"), new Json("{\"letter\":65535,\"optional\":null}"));
        assertEquals(List.of(new Letter(new Letter.Value('c', 'c')), new Letter(new Letter.Value('\uffff', null))),
            ParquetFixture.decode(context, Letter.class, ParquetFixture.encode(context, Json.class, documents)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"letter\":65601} | Cannot read the number 65601 as a char",
        "{\"letter\":-1}    | Cannot read the number -1 as a char",
        "{\"letter\":\"ab\"} | Cannot read a char from text of the length 2",
        "{\"letter\":true}  | Not a number",
    })
    void aCharInADocumentThatIsNotOneIsRefused(String document, String message) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json(document)));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Letter.class, file));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        assertTrue(e.getMessage().contains("in the column [value]"), e.getMessage());
    }

    @Test
    void binaryDataInADocument() throws IOException {
        List<Json> documents = List.of(new Json("{\"data\":[1,-128,127],\"optional\":\"AQI=\"}"), new Json("{\"data\":\"\",\"optional\":null}"));
        List<Binary> records = ParquetFixture.decode(context, Binary.class, ParquetFixture.encode(context, Json.class, documents));
        assertArrayEquals(new byte[] {1, -128, 127}, records.getFirst().value().data());
        assertArrayEquals(new byte[] {1, 2}, records.getFirst().value().optional());
        assertEquals(0, records.getLast().value().data().length);
        assertNull(records.getLast().value().optional());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"data\":[300]}                 | Cannot read the number 300 as a byte",
        "{\"data\":[],\"optional\":[-129]} | Cannot read the number -129 as a byte",
        "{\"data\":[1.5]}                 | Cannot read the number 1.5 as a byte",
        "{\"data\":[\"a\"]}               | Not a number",
        "{\"data\":[null]}                | Not a number",
        "{\"data\":\"?\"}                 | Not Base64",
        "{\"data\":1}                     | Not binary data",
    })
    void binaryDataThatIsNotValidIsRefused(String document, String message) throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json(document)));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Binary.class, file));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        assertTrue(e.getMessage().contains("[value]"), e.getMessage());
    }

    @Test
    void aDocumentHasNoNumberThatIsNotFinite() {
        for (double value : new double[] {Double.NaN, Double.POSITIVE_INFINITY}) {
            SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, AnyJson.class, List.of(new AnyJson(Map.of("x", value)))));
            assertTrue(e.getMessage().contains("because JSON has no such number"), e.getMessage());
        }
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, AnyJson.class, List.of(new AnyJson(Map.of("x", Float.NaN)))));
        assertTrue(e.getMessage().contains("Cannot write NaN to the column [value]"), e.getMessage());

        JsonNode tree = JsonNode.createArrayNode(List.of(JsonNode.createObjectNode(Map.of("x", JsonNode.createNumberNode(Double.NaN)))));
        e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, Trees.class, List.of(new Trees(tree, null, List.of(), Map.of()))));
        assertTrue(e.getMessage().contains("Cannot write NaN to the column [tree]"), e.getMessage());
    }

    @Test
    void theNestingOfADocumentIsLimited() throws IOException {
        ByteBuffer allowed = ParquetFixture.encode(context, Json.class, List.of(new Json("[[[1]]]")));
        ByteBuffer tooDeep = ParquetFixture.encode(context, Json.class, List.of(new Json("[[[[1]]]]")));
        try (ApplicationContext limited = ApplicationContext.run(Map.of("micronaut.serde.maximum-nesting-depth", 3))) {
            assertEquals(1, ParquetFixture.decode(limited, Tree.class, allowed).getFirst().value().get(0).get(0).get(0).getIntValue());
            SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(limited, Tree.class, tooDeep));
            assertTrue(e.getMessage().contains("Maximum nesting depth of 3 exceeded"), e.getMessage());

            // What is written can be read
            List<Trees> trees = List.of(new Trees(ParquetFixture.decode(context, Tree.class, allowed).getFirst().value(), null, List.of(), Map.of()));
            assertEquals(trees, ParquetFixture.decode(limited, Trees.class, ParquetFixture.encode(limited, Trees.class, trees)));
            List<Trees> deepTrees = List.of(new Trees(ParquetFixture.decode(context, Tree.class, tooDeep).getFirst().value(), null, List.of(), Map.of()));
            e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(limited, Trees.class, deepTrees));
            assertTrue(e.getMessage().contains("Maximum nesting depth of 3 exceeded"), e.getMessage());
        }
    }

    @Test
    void aDocumentIsATreeWithinATree() throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"a\":1}")));
        assertEquals(JsonNode.from(Map.of("value", Map.of("a", 1))), ParquetFixture.decode(context, JsonNode.class, file).getFirst());
        // The type has no part in how an untyped value is read, so it is the text that is stored
        assertEquals(Map.of("value", "{\"a\":1}"), ParquetFixture.decode(context, Argument.mapOf(String.class, Object.class), InputFile.of(file)).getFirst());
    }

    @Test
    void aTreeCanBeWrittenToAColumnOfItsShape() throws IOException {
        FileSchema schema = FileSchema.builder("shape")
            .struct("value", RepetitionType.REQUIRED, value -> value.primitive("a", PhysicalType.INT32, RepetitionType.REQUIRED))
            .build();
        Tree tree = new Tree(JsonNode.from(Map.of("a", 1)));
        assertEquals(List.of(tree), ParquetFixture.decode(context, Tree.class, ParquetFixture.encode(context, Tree.class, schema, List.of(tree))));
    }

    @Test
    void shapesAndBsonAreBinary() throws IOException {
        byte[] bson = {5, 0, 0, 0, 0};
        ByteBuffer file = ParquetFixture.encode(context, Place.class, List.of(new Place(POINT, POINT, bson, new byte[][] {POINT, POINT})));
        Place place = ParquetFixture.decode(context, Place.class, file).getFirst();
        assertArrayEquals(POINT, place.shape());
        assertArrayEquals(POINT, place.area());
        assertArrayEquals(bson, place.document());
        assertTrue(Arrays.deepEquals(new byte[][] {POINT, POINT}, place.path()));

        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, PlaceText.class, file));
        assertTrue(e.getMessage().contains("Cannot read text from the column [shape] of the type GEOMETRY(EPSG:3857)"), e.getMessage());
    }

    @Test
    void halfPrecisionIsRounded() throws IOException {
        List<Half> records = List.of(new Half(0.1f, null, new float[] {0.1f, 1, -65504}, List.of(1f / 3)), new Half(1e-9f, 2f, new float[3], List.of()));
        List<Half> read = ParquetFixture.decode(context, Half.class, ParquetFixture.encode(context, Half.class, records));
        assertEquals(half(0.1f), read.getFirst().value());
        assertNull(read.getFirst().optional());
        assertArrayEquals(new float[] {half(0.1f), 1, -65504}, read.getFirst().vector());
        assertEquals(List.of(half(1f / 3)), read.getFirst().list());
        assertEquals(0, read.get(1).value());
        assertEquals(2, read.get(1).optional());

        // The last value that is nearer to the maximum than to the next power of two
        Half largest = new Half(Math.nextDown(65520f), null, new float[3], List.of());
        assertEquals(65504, ParquetFixture.decode(context, Half.class, ParquetFixture.encode(context, Half.class, List.of(largest))).getFirst().value());
    }

    @ParameterizedTest
    @ValueSource(floats = {65520, -1e10f})
    void aNumberThatIsTooLargeForHalfPrecisionIsRefused(float value) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> ParquetFixture.encode(context, Half.class, List.of(new Half(value, null, new float[3], List.of()))));
        assertTrue(e.getMessage().contains("value"), e.getMessage());
    }

    @Test
    void fileReferences() throws IOException {
        PqFile external = PqFile.external("s3://photos/1.png", 10, 20).withContentType("image/png");
        PqFile inline = PqFile.inline(new byte[] {1, 2});
        List<Photos> records = List.of(
            new Photos(1, external, inline, List.of(external, inline), Map.of("k", external)),
            new Photos(2, inline, null, List.of(), Map.of()));
        ByteBuffer file = ParquetFixture.encode(context, Photos.class, records);
        assertEquals(records, ParquetFixture.decode(context, Photos.class, file));

        PhotoFields fields = ParquetFixture.decode(context, PhotoFields.class, file).getFirst();
        assertEquals(new PhotoFields(new PhotoFields.Fields("s3://photos/1.png", 10L, 20L, "image/png", null)), fields);
    }

    @Test
    void aFileReferenceNeedsAColumnForIt() throws IOException {
        SerdeException e = assertThrows(SerdeException.class,
            () -> ParquetFixture.encode(context, AnyFile.class, List.of(new AnyFile(new AnyFile.Holder(PqFile.external("x"))))));
        assertTrue(e.getMessage().contains("Cannot write a file reference to [value], which is not a FILE column"), e.getMessage());

        FileSchema schema = FileSchema.builder("text").primitive("photo", LogicalType.string(), RepetitionType.REQUIRED).build();
        e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, Photo.class, schema, List.of(new Photo(PqFile.external("x")))));
        assertTrue(e.getMessage().contains("Cannot write a file reference to the column [photo] of the type TEXT"), e.getMessage());

        ByteBuffer text = ParquetFixture.byHand(schema, List.of("x"), (row, value) -> row.setString("photo", value));
        e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Photo.class, text));
        assertTrue(e.getMessage().contains("Cannot read a file reference"), e.getMessage());

        FileSchema group = FileSchema.builder("group")
            .struct("photo", RepetitionType.REQUIRED, photo -> photo.primitive("uri", LogicalType.string(), RepetitionType.REQUIRED))
            .build();
        ByteBuffer struct = ParquetFixture.byHand(group, List.of("x"), (row, value) -> row.setStruct("photo", photo -> photo.setString("uri", value)));
        e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Photo.class, struct));
        assertTrue(e.getMessage().contains("Cannot read a file reference from the column [photo] of the type group"), e.getMessage());
    }

    @Test
    void aNumberInADocumentKeepsItsDigits() throws IOException {
        Map<String, Object> numbers = new LinkedHashMap<>();
        numbers.put("double", 1.5);
        numbers.put("large", 1e300);
        numbers.put("decimal", new BigDecimal("1.50"));
        numbers.put("digits", new BigDecimal("12345678901234567890.123456789"));
        numbers.put("integer", new BigInteger("123456789012345678901234567890"));
        List<AnyJson> records = List.of(new AnyJson(numbers));
        assertEquals(records, ParquetFixture.decode(context, AnyJson.class, ParquetFixture.encode(context, AnyJson.class, records)));
    }

    @ParameterizedTest
    @CsvSource({"42", "9007199254740993", "123456789012345678901234567890", "0.1", "1.50", "1E+2", "-0.0"})
    void aDecimalInADocumentKeepsItsScale(BigDecimal value) throws IOException {
        List<Amount> records = List.of(new Amount(new Amount.Value(value, null)), new Amount(new Amount.Value(value, value)));
        assertEquals(records, ParquetFixture.decode(context, Amount.class, ParquetFixture.encode(context, Amount.class, records)));
    }

    @Test
    void aDocumentDoesNotHaveAKeyTwice() {
        Map<Object, Object> keys = new LinkedHashMap<>();
        keys.put(1, "a");
        keys.put("1", "b");
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, AnyJson.class, List.of(new AnyJson(Map.of("x", keys)))));
        assertTrue(e.getMessage().contains("Cannot write the key [1] twice to the column [value]"), e.getMessage());
    }

    @Test
    void keysOfADocumentAreNotReadAsTheSameKey() throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"keys\":{\"1\":\"a\",\"2\":\"b\"}}")));
        assertEquals(List.of(new Keys(new Keys.Value(Map.of(1, "a", 2, "b")))), ParquetFixture.decode(context, Keys.class, file));

        ByteBuffer same = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"keys\":{\"1\":\"a\",\"01\":\"b\"}}")));
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Keys.class, same));
        assertTrue(e.getMessage().contains("The keys [1] and [01] in the column [value] are the same Integer"), e.getMessage());

        ByteBuffer map = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"1\":\"a\",\"01\":\"b\"}")));
        e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, KeysOnly.class, map));
        assertTrue(e.getMessage().contains("The keys [1] and [01] in the column [value] are the same Integer"), e.getMessage());
    }

    @Test
    void theLastValueOfAKeyThatADocumentHasTwiceCounts() throws IOException {
        ByteBuffer file = ParquetFixture.encode(context, Json.class, List.of(new Json("{\"keys\":{\"1\":\"a\",\"2\":\"b\",\"1\":\"c\"}}")));
        assertEquals(List.of(new Keys(new Keys.Value(Map.of(1, "c", 2, "b")))), ParquetFixture.decode(context, Keys.class, file));
    }

    @Test
    void whatIsWrittenToADocumentCanBeRead() throws IOException {
        Object deep = 1;
        for (int i = 0; i < 600; i++) {
            deep = List.of(deep);
        }
        List<AnyJson> records = List.of(new AnyJson(Map.of("k".repeat(60_000), 1)), new AnyJson(Map.of("deep", deep)),
            new AnyJson(Map.of("digits", BigInteger.TEN.pow(999).negate())), new AnyJson(Map.of("digits", new BigDecimal(BigInteger.TEN.pow(999), 5))));
        assertEquals(records, ParquetFixture.decode(context, AnyJson.class, ParquetFixture.encode(context, AnyJson.class, records)));

        for (Object number : List.of(BigInteger.TEN.pow(1000), new BigDecimal(BigInteger.TEN.pow(1000), 1), new BigDecimal(BigInteger.TEN.pow(999), -5))) {
            SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.encode(context, AnyJson.class, List.of(new AnyJson(Map.of("x", number)))));
            assertTrue(e.getMessage().contains("Cannot write a number with more than 1000 digits to the column [value]"), e.getMessage());
        }
    }

    @Test
    void aFloatingPointNumberOfAVariantIsExact(@TempDir Path directory) throws IOException, SQLException {
        Path path = directory.resolve("variants.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:"); Statement statement = connection.createStatement()) {
            statement.execute("""
                COPY (SELECT {'number': 1152921504606846976::DOUBLE, 'huge': 1152921504606846976::FLOAT, 'amount': 1152921504606846976::DOUBLE}::VARIANT AS value)
                TO '%s' (FORMAT parquet, COMPRESSION gzip)""".formatted(path));
        }
        BigInteger expected = BigInteger.TWO.pow(60);
        assertEquals(List.of(new Exact(new Exact.Value(expected.longValue(), expected, new BigDecimal(expected)))),
            ParquetFixture.decode(context, Argument.of(Exact.class), InputFile.of(path)));

        Path infinite = directory.resolve("infinite.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:"); Statement statement = connection.createStatement()) {
            statement.execute("COPY (SELECT {'value': 'Infinity'::DOUBLE}::VARIANT AS value) TO '%s' (FORMAT parquet, COMPRESSION gzip)".formatted(infinite));
        }
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Argument.of(Amount.class), InputFile.of(infinite)));
        assertTrue(e.getMessage().contains("Cannot read the number Infinity as a BigDecimal, in the column [value]"), e.getMessage());
    }

    @Test
    void duckDbReadsThem(@TempDir Path directory) throws IOException, SQLException {
        Path path = directory.resolve("types.parquet");
        write(path, ParquetFixture.encode(context, Shared.class, List.of(
            new Shared(Map.of("a", 1), JsonNode.from(List.of(1, 2)), POINT, 0.5f, new float[] {0.5f, 2}))));
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:"); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("""
                 SELECT typeof(object), object->>'a', tree::VARCHAR, half, vector[2], typeof(shape)
                 FROM read_parquet('%s')""".formatted(path))) {
            assertTrue(rows.next());
            assertEquals("JSON", rows.getString(1));
            assertEquals("1", rows.getString(2));
            assertEquals("[1,2]", rows.getString(3));
            assertEquals(0.5f, rows.getFloat(4));
            assertEquals(2f, rows.getFloat(5));
            assertTrue(rows.getString(6).startsWith("GEOMETRY") || rows.getString(6).equals("BLOB"), rows.getString(6));
        }
    }

    @Test
    void variantsOfDuckDb(@TempDir Path directory) throws IOException, SQLException {
        Path path = directory.resolve("variants.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:"); Statement statement = connection.createStatement()) {
            statement.execute("""
                COPY (
                    SELECT * FROM (VALUES
                        (1, {'id': 5000000000, 'small': 7::TINYINT, 'name': 'x', 'ok': true, 'real': 0.5::FLOAT, 'precise': 0.1::DOUBLE, 'amount': 1.50::DECIMAL(9, 2),
                             'day': DATE '2024-02-29', 'at': TIMESTAMPTZ '2024-01-02 03:04:05+00', 'ref': '00000000-0000-0001-0000-000000000002'::UUID,
                             'data': 'ab'::BLOB, 'most': 'Infinity'::DOUBLE, 'tags': ['a', 'b'], 'inner': {'none': NULL}}::VARIANT),
                        (2, [1, 2]::VARIANT),
                        (3, 'text'::VARIANT),
                        (4, NULL::VARIANT)
                    ) t(id, value) ORDER BY id
                ) TO '%s' (FORMAT parquet, COMPRESSION gzip)""".formatted(path));
        }
        List<Tree> trees = ParquetFixture.decode(context, Argument.of(Tree.class), InputFile.of(path));
        JsonNode object = trees.getFirst().value();
        assertEquals(5000000000L, object.get("id").getLongValue());
        assertEquals("x", object.get("name").getStringValue());
        assertEquals(new BigDecimal("1.50"), object.get("amount").getBigDecimalValue());
        assertEquals("2024-02-29", object.get("day").getStringValue());
        assertEquals("2024-01-02T03:04:05Z", object.get("at").getStringValue());
        assertEquals("YWI=", object.get("data").getStringValue());
        assertTrue(object.get("inner").get("none").isNull());
        assertEquals(List.of(1, 2), List.of(trees.get(1).value().get(0).getIntValue(), trees.get(1).value().get(1).getIntValue()));
        assertEquals("text", trees.get(2).value().getStringValue());
        assertNull(trees.get(3).value());

        try (var reader = context.getBean(ParquetMapper.class).reader(path, Variant.class, ParquetReadOptions.builder().limit(1).build())) {
            Variant.Fields fields = reader.stream().toList().getFirst().value();
            assertEquals(new Variant.Fields(5000000000L, (byte) 7, "x", true, 0.5f, 0.1, new BigDecimal("1.50"), LocalDate.of(2024, 2, 29),
                Instant.parse("2024-01-02T03:04:05Z"), new UUID(1, 2), fields.data(), Double.POSITIVE_INFINITY, List.of("a", "b")), fields);
            assertArrayEquals(new byte[] {'a', 'b'}, fields.data());
        }
        try (var reader = context.getBean(ParquetMapper.class).reader(path, Argument.mapOf(String.class, Object.class))) {
            List<Map<String, Object>> records = reader.stream().toList();
            assertEquals("x", ((Map<?, ?>) records.getFirst().get("value")).get("name"));
            assertEquals("text", records.get(2).get("value"));
        }
        SerdeException e = assertThrows(SerdeException.class, () -> ParquetFixture.decode(context, Argument.of(Variant.class), InputFile.of(path)));
        assertTrue(e.getMessage().contains("Cannot read an object from the column [value] of the type VARIANT"), e.getMessage());
    }

    private static float half(float value) {
        return Float.float16ToFloat(Float.floatToFloat16(value));
    }

    private static void write(Path path, ByteBuffer content) throws IOException {
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            file.write(content);
        }
    }

    @Serdeable
    @ParquetSchema
    record Trees(JsonNode tree, @Nullable JsonNode optional, List<JsonNode> list, Map<String, JsonNode> map) {
    }

    @Serdeable
    record Texts(String tree, @Nullable String optional, List<String> list, Map<String, String> map) {
    }

    @Serdeable
    @ParquetSchema
    record Event(long id,
                 @ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object> attributes,
                 @ParquetField(logicalType = ParquetLogicalType.JSON) Details details,
                 @ParquetField(logicalType = ParquetLogicalType.JSON) Code code) {
    }

    @Serdeable
    record EventText(String attributes, String details) {
    }

    @Serdeable
    record Code(@JsonValue String value) {
    }

    @Serdeable
    record Details(char letter, byte tiny, short small, int number, long big, float real, double precise, BigInteger huge, BigDecimal amount,
                   LocalDate day, UUID id, byte[] data, List<String> empty, @Nullable String nothing, Inner inner) {

        Details withoutData() {
            return new Details(letter, tiny, small, number, big, real, precise, huge, amount, day, id, null, empty, nothing, inner);
        }

        @Serdeable
        record Inner(List<String> tags) {
        }
    }

    @Serdeable
    @ParquetSchema
    record Folder(@ParquetField(logicalType = ParquetLogicalType.JSON) Node root) {

        @Serdeable
        record Node(String name, List<Node> children) {
        }
    }

    @Serdeable
    @ParquetSchema
    record Json(@ParquetField(logicalType = ParquetLogicalType.JSON) String value) {
    }

    @Serdeable
    @ParquetSchema
    record AnyJson(@ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object> value) {
    }

    @Serdeable
    record Number(Value value) {

        @Serdeable
        record Value(int value) {
        }
    }

    @Serdeable
    record Large(Value value) {

        @Serdeable
        record Value(@Nullable Float real, @Nullable Double precise, @Nullable BigInteger huge) {
        }
    }

    @Serdeable
    @ParquetSchema
    record Amount(@ParquetField(logicalType = ParquetLogicalType.JSON) Value value) {

        @Serdeable
        record Value(BigDecimal value, @Nullable BigDecimal optional) {
        }
    }

    @Serdeable
    record Keys(Value value) {

        @Serdeable
        record Value(Map<Integer, String> keys) {
        }
    }

    @Serdeable
    record KeysOnly(Map<Integer, String> value) {
    }

    @Serdeable
    record Letter(Value value) {

        @Serdeable
        record Value(char letter, @Nullable Character optional) {
        }
    }

    @Serdeable
    record Exact(Value value) {

        @Serdeable
        record Value(long number, BigInteger huge, BigDecimal amount) {
        }
    }

    @Serdeable
    record Tree(@Nullable JsonNode value) {
    }

    @Serdeable
    @ParquetSchema
    record AnyTree(JsonNode value) {
    }

    @Serdeable
    @ParquetSchema
    record Place(@ParquetField(logicalType = ParquetLogicalType.GEOMETRY, crs = "EPSG:3857") byte[] shape,
                 @ParquetField(logicalType = ParquetLogicalType.GEOGRAPHY) byte[] area,
                 @ParquetField(logicalType = ParquetLogicalType.BSON) byte[] document,
                 @ParquetField(logicalType = ParquetLogicalType.GEOMETRY) byte[][] path) {
    }

    @Serdeable
    record PlaceText(String shape) {
    }

    @Serdeable
    @ParquetSchema
    record Half(@ParquetField(logicalType = ParquetLogicalType.FLOAT16) float value,
                @ParquetField(logicalType = ParquetLogicalType.FLOAT16) @Nullable Float optional,
                @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 3) float[] vector,
                List<@ParquetField(logicalType = ParquetLogicalType.FLOAT16) Float> list) {
    }

    @Serdeable
    @ParquetSchema
    record Photo(PqFile photo) {
    }

    @Serdeable
    @ParquetSchema
    record Photos(long id, PqFile photo, @Nullable PqFile thumbnail, List<PqFile> more, Map<String, PqFile> named) {
    }

    @Serdeable
    record PhotoFields(Fields photo) {

        @Serdeable
        record Fields(@Nullable String uri, @Nullable Long offset, @Nullable Long size, @Nullable String content_type, @Nullable String checksum) {
        }
    }

    @Serdeable
    @ParquetSchema
    record AnyFile(@ParquetField(logicalType = ParquetLogicalType.JSON) Holder value) {

        @Serdeable
        record Holder(PqFile file) {
        }
    }

    @Serdeable
    @ParquetSchema
    record Shared(@ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object> object, JsonNode tree,
                  @ParquetField(logicalType = ParquetLogicalType.GEOMETRY) byte[] shape,
                  @ParquetField(logicalType = ParquetLogicalType.FLOAT16) float half,
                  @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 2) float[] vector) {
    }

    @Serdeable
    record Variant(Fields value) {

        @Serdeable
        record Fields(long id, byte small, String name, boolean ok, float real, double precise, BigDecimal amount, LocalDate day, Instant at, UUID ref,
                      byte[] data, double most, List<String> tags) {
        }
    }

    @Serdeable
    record Binary(Value value) {

        @Serdeable
        record Value(byte[] data, @io.micronaut.core.annotation.Nullable byte[] optional) {
        }
    }
}
