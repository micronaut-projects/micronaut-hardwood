package io.micronaut.hardwood.processor

import dev.hardwood.metadata.LogicalType
import dev.hardwood.metadata.PhysicalType
import dev.hardwood.schema.FileSchema
import dev.hardwood.schema.SchemaNode
import spock.lang.Unroll

import static dev.hardwood.metadata.LogicalType.TimeUnit.MILLIS
import static dev.hardwood.metadata.LogicalType.TimeUnit.NANOS
import static dev.hardwood.metadata.RepetitionType.OPTIONAL
import static dev.hardwood.metadata.RepetitionType.REQUIRED

class ParquetFieldSpec extends AbstractParquetSchemaSpec {

    @Unroll
    void "#component maps to #expected"() {
        expect:
        schemaOf('Holder', """
@ParquetSchema
record Holder($component) {
}

record Tree(String name, List<Tree> children, Object anything) {
}

record Code(@JsonValue String value) {
}
""").toString() == FileSchema.builder("holder").primitive("value", expected, repetition).build().toString()

        where:
        component                                                          | expected                              | repetition
        '@ParquetField(precision = 10, scale = 2) BigDecimal value'        | LogicalType.decimal(10, 2)            | REQUIRED
        '@ParquetField(precision = 5) BigDecimal value'                    | LogicalType.decimal(5, 0)             | REQUIRED
        '@ParquetField(precision = 38, scale = 38) @Nullable BigDecimal value' | LogicalType.decimal(38, 38)       | OPTIONAL
        '@ParquetField(precision = 20) BigInteger value'                   | LogicalType.decimal(20, 0)            | REQUIRED
        '@ParquetField(precision = 9, scale = 1) Optional<BigDecimal> value' | LogicalType.decimal(9, 1)           | OPTIONAL
        'Optional<@ParquetField(precision = 9, scale = 1) BigDecimal> value' | LogicalType.decimal(9, 1)           | OPTIONAL
        '@ParquetField(unit = TimeUnit.MILLIS) Instant value'              | LogicalType.timestamp(true, MILLIS)   | REQUIRED
        '@ParquetField(unit = TimeUnit.NANOS) LocalDateTime value'         | LogicalType.timestamp(false, NANOS)   | REQUIRED
        '@ParquetField(unit = TimeUnit.NANOS) LocalTime value'             | LogicalType.time(false, NANOS)        | REQUIRED
        '@ParquetField(unit = TimeUnit.MILLIS) OffsetDateTime value'       | LogicalType.timestamp(true, MILLIS)   | REQUIRED
        '@ParquetField(unit = TimeUnit.MILLIS) ZonedDateTime value'        | LogicalType.timestamp(true, MILLIS)   | REQUIRED
        '@ParquetField String value'                                       | LogicalType.string()                  | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.DEFAULT) String value' | LogicalType.string()              | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.JSON) String value' | LogicalType.json()                   | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.JSON) @Nullable Map<String, Object> value' | LogicalType.json() | OPTIONAL
        '@ParquetField(logicalType = ParquetLogicalType.JSON) Tree value'  | LogicalType.json()                    | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.JSON) Code value'  | LogicalType.json()                    | REQUIRED
        'JsonNode value'                                                   | LogicalType.json()                    | REQUIRED
        '@Nullable JsonNode value'                                         | LogicalType.json()                    | OPTIONAL
        '@ParquetField(logicalType = ParquetLogicalType.JSON) JsonNode value' | LogicalType.json()                 | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.BSON) byte[] value' | LogicalType.bson()                   | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.GEOMETRY) byte[] value' | LogicalType.geometry(null)       | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.GEOMETRY, crs = "EPSG:3857") Optional<byte[]> value' | LogicalType.geometry('EPSG:3857') | OPTIONAL
        '@ParquetField(logicalType = ParquetLogicalType.GEOGRAPHY) byte[] value' | LogicalType.geography(null, null) | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.FLOAT16) float value' | LogicalType.float16()              | REQUIRED
        '@ParquetField(logicalType = ParquetLogicalType.FLOAT16) @Nullable Float value' | LogicalType.float16()    | OPTIONAL
    }

    void "a duration is a number of nanoseconds"() {
        expect:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(Duration value) {
}
''').toString() == FileSchema.builder("holder").primitive("value", PhysicalType.INT64, REQUIRED).build().toString()
    }

    @Unroll
    void "#component maps to a vector of #element"() {
        expect:
        schemaOf('Holder', """
@ParquetSchema
record Holder($component) {
}
""").toString() == FileSchema.builder("holder").finiteVector("value", repetition, 3, e -> e.primitive(element)).build().toString()

        where:
        component                                                 | element              | repetition
        '@ParquetField(dimensions = 3) float[] value'             | PhysicalType.FLOAT   | REQUIRED
        '@ParquetField(dimensions = 3) double[] value'            | PhysicalType.DOUBLE  | REQUIRED
        '@ParquetField(dimensions = 3) int[] value'               | PhysicalType.INT32   | REQUIRED
        '@ParquetField(dimensions = 3) long[] value'              | PhysicalType.INT64   | REQUIRED
        '@ParquetField(dimensions = 3) boolean[] value'           | PhysicalType.BOOLEAN | REQUIRED
        '@ParquetField(dimensions = 3) List<Duration> value'      | PhysicalType.INT64   | REQUIRED
        '@ParquetField(dimensions = 3) @Nullable List<Float> value' | PhysicalType.FLOAT | OPTIONAL
        '@ParquetField(dimensions = 3, logicalType = ParquetLogicalType.FLOAT16) float[] value' | LogicalType.float16() | REQUIRED
        '@ParquetField(dimensions = 3) List<@ParquetField(logicalType = ParquetLogicalType.FLOAT16) Float> value' | LogicalType.float16() | REQUIRED
    }

    void "a file reference is a column of its own, an element or a map value"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(PqFile photo, @Nullable @ParquetField(fieldId = 4) PqFile other, List<PqFile> more, Map<String, @Nullable PqFile> named) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .file("photo", REQUIRED)
            .file("other", OPTIONAL, g -> g.fieldId(4))
            .list("more", REQUIRED, e -> e.file(REQUIRED))
            .map("named", REQUIRED, k -> k.primitive(LogicalType.string()), v -> v.file(OPTIONAL))
            .build()
            .toString()
        fieldIds(schema) == [other: 4]
    }

    void "a logical type on an array describes its elements"() {
        expect:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(@ParquetField(logicalType = ParquetLogicalType.JSON) String[] documents,
              @ParquetField(logicalType = ParquetLogicalType.GEOMETRY, crs = "EPSG:3857") byte[][] shapes,
              List<@ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object>> events) {
}
''').toString() == FileSchema.builder("holder")
            .list("documents", REQUIRED, e -> e.primitive(LogicalType.json(), REQUIRED))
            .list("shapes", REQUIRED, e -> e.primitive(LogicalType.geometry('EPSG:3857'), REQUIRED))
            .list("events", REQUIRED, e -> e.primitive(LogicalType.json(), REQUIRED))
            .build()
            .toString()
    }

    void "options on a type argument apply to elements, keys and values"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(List<@ParquetField(precision = 10, scale = 2) BigDecimal> amounts,
              Map<@ParquetField(fieldId = 3) String, @ParquetField(unit = TimeUnit.MILLIS, fieldId = 4) @Nullable Instant> times) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .list("amounts", REQUIRED, e -> e.primitive(LogicalType.decimal(10, 2), REQUIRED))
            .map("times", REQUIRED, k -> k.primitive(LogicalType.string(), c -> c.fieldId(3)), v -> v.primitive(LogicalType.timestamp(true, MILLIS), OPTIONAL, c -> c.fieldId(4)))
            .build()
            .toString()
    }

    void "options on an array are divided between the array and its elements"() {
        expect:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(@ParquetField(fieldId = 1, precision = 10, scale = 2) BigDecimal[] amounts,
              @ParquetField(unit = TimeUnit.MILLIS) Instant[][] times,
              List<@ParquetField(precision = 4) BigDecimal[]> nested) {
}
''').toString() == FileSchema.builder("holder")
            .list("amounts", REQUIRED, g -> g.fieldId(1), e -> e.primitive(LogicalType.decimal(10, 2), REQUIRED))
            .list("times", REQUIRED, e -> e.list(REQUIRED, i -> i.primitive(LogicalType.timestamp(true, MILLIS), REQUIRED)))
            .list("nested", REQUIRED, e -> e.list(REQUIRED, i -> i.primitive(LogicalType.decimal(4, 0), REQUIRED)))
            .build()
            .toString()
    }

    void "every kind of column can have a field id"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(@ParquetField(fieldId = 0) long id,
              @ParquetField(fieldId = 2) String name,
              @ParquetField(fieldId = 3) Address address,
              @ParquetField(fieldId = 4) List<@ParquetField(fieldId = 5) Address> addresses,
              @ParquetField(fieldId = 6) Map<@ParquetField(fieldId = 7) String, @ParquetField(fieldId = 8) Integer> scores,
              @ParquetField(fieldId = 9, dimensions = 2) float[] embedding,
              @ParquetField(fieldId = 10) Optional<String> nickname,
              int plain) {
}

record Address(@ParquetField(fieldId = 20) String city) {
}
''')

        then:
        fieldIds(schema) == [
            'id': 0,
            'name': 2,
            'address': 3,
            'address.city': 20,
            'addresses': 4,
            'addresses.list.element': 5,
            'addresses.list.element.city': 20,
            'scores': 6,
            'scores.key_value.key': 7,
            'scores.key_value.value': 8,
            'embedding': 9,
            'nickname': 10
        ]
    }

    void "a type with a value member has the column of that member"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(Cents price, @Nullable Cents discount, Level level, List<Code> codes, Amount amount,
              @ParquetField(precision = 6, scale = 3) Amount precise, Nothing nothing) {
}

record Cents(@JsonValue long value) {
}

enum Level {
    LOW, HIGH;
    @JsonValue
    public int code() { return ordinal(); }
}

class Code {
    @JsonValue
    public String text() { return "a"; }
}

record Amount(@JsonValue @ParquetField(precision = 10, scale = 2) BigDecimal value) {
}

record Nothing(@JsonValue @Nullable String value) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .primitive("price", PhysicalType.INT64, REQUIRED)
            .primitive("discount", PhysicalType.INT64, OPTIONAL)
            .primitive("level", PhysicalType.INT32, REQUIRED)
            .list("codes", REQUIRED, e -> e.primitive(LogicalType.string(), REQUIRED))
            .primitive("amount", LogicalType.decimal(10, 2), REQUIRED)
            .primitive("precise", LogicalType.decimal(6, 3), REQUIRED)
            .primitive("nothing", LogicalType.string(), OPTIONAL)
            .build()
            .toString()
    }

    void "options of a wrapper and its value are combined"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(@ParquetField(fieldId = 1) Optional<@ParquetField(precision = 10, scale = 2) BigDecimal> amount,
              @ParquetField(fieldId = 2) Moment moment) {
}

record Moment(@JsonValue @ParquetField(unit = TimeUnit.NANOS) Instant value) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .primitive("amount", LogicalType.decimal(10, 2), OPTIONAL, c -> c.fieldId(1))
            .primitive("moment", LogicalType.timestamp(true, NANOS), REQUIRED, c -> c.fieldId(2))
            .build()
            .toString()
    }

    void "a property takes over the field id of a value member unless it has one"() {
        expect:
        fieldIds(schemaOf('Holder', '''
@ParquetSchema
record Holder(Code inherited, @ParquetField(fieldId = 8) Code overridden, @ParquetField(fieldId = 9) Optional<Code> optional, List<Code> list) {
}

record Code(@JsonValue @ParquetField(fieldId = 7) long value) {
}
''')) == [inherited: 7, overridden: 8, optional: 9, 'list.list.element': 7]
    }

    void "the elements of a vector can have a field id"() {
        expect:
        fieldIds(schemaOf('Holder', '''
@ParquetSchema
record Holder(@ParquetField(fieldId = 6, dimensions = 3) List<@ParquetField(fieldId = 7) Float> vector,
              @ParquetField(dimensions = 3) List<@ParquetField(fieldId = 8) Float> elementOnly,
              @ParquetField(dimensions = 3) List<@ParquetField(fieldId = 9, logicalType = ParquetLogicalType.FLOAT16) Float> half) {
}
''')) == [vector: 6, 'vector.list.element': 7, 'elementOnly.list.element': 8, 'half.list.element': 9]
    }

    @Unroll
    void "[#component] fails the compilation"() {
        when:
        schemaOf('Holder', """
@ParquetSchema
record Holder($component) {
}

enum Level {
    LOW, HIGH;
    @JsonValue
    public int code() { return ordinal(); }
}

record Loop(@JsonValue Loop next) {
}

record Custom(@JsonValue @Serdeable.Serializable(using = TextSerde.class) long number) {
}

class TextSerde implements io.micronaut.serde.Serializer<Long> {
    public void serialize(io.micronaut.serde.Encoder encoder, EncoderContext context, io.micronaut.core.type.Argument<? extends Long> type, Long value) {
    }
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: property [value] $message")

        where:
        component                                                    | message
        'BigDecimal value'                                           | 'has type [java.math.BigDecimal] without a precision'
        'BigInteger value'                                           | 'has type [java.math.BigInteger] without a precision'
        'List<BigDecimal> value'                                     | 'has type [java.math.BigDecimal] without a precision'
        '@ParquetField(scale = 2) BigDecimal value'                  | 'has type [java.math.BigDecimal] without a precision'
        '@ParquetField(precision = 0) BigDecimal value'              | 'has precision 0 and scale 0'
        '@ParquetField(precision = 2, scale = 3) BigDecimal value'   | 'has precision 2 and scale 3'
        '@ParquetField(precision = 2, scale = -1) BigDecimal value'  | 'has precision 2 and scale -1'
        '@ParquetField(precision = 5, scale = 1) BigInteger value'   | 'sets a scale, which a BigInteger does not have'
        '@ParquetField(precision = 5) long value'                    | 'sets a precision or scale, which only a BigDecimal or BigInteger has'
        '@ParquetField(precision = 5) List<BigDecimal> value'        | 'sets a precision or scale, which only a BigDecimal or BigInteger has'
        '@ParquetField(unit = TimeUnit.NANOS) LocalDate value'       | 'sets a time unit, which only a time or timestamp has'
        '@ParquetField(unit = TimeUnit.NANOS) Duration value'        | 'sets a time unit, which only a time or timestamp has'
        '@ParquetField(dimensions = 3) String value'                 | 'sets dimensions, which only an array or collection has'
        '@ParquetField(dimensions = 3) byte[] value'                 | 'sets dimensions, which only an array or collection has'
        '@ParquetField(dimensions = 0) float[] value'                | 'has 0 dimensions'
        '@ParquetField(dimensions = 3) String[] value'               | 'sets dimensions, but its elements are not a required boolean'
        '@ParquetField(dimensions = 3) short[] value'                | 'sets dimensions, but its elements are not a required boolean'
        '@ParquetField(dimensions = 3) List<LocalDate> value'        | 'sets dimensions, but its elements are not a required boolean'
        '@ParquetField(dimensions = 3) List<@Nullable Float> value'  | 'sets dimensions, but its elements are not a required boolean'
        '@ParquetField(fieldId = -2) long value'                     | 'has the field id -2, which is negative'
        '@ParquetField(fieldId = 1) long other, @ParquetField(fieldId = 1) long value' | 'has the field id 1, which another property has too'
        'Map<Level, String> value'                                   | 'is a map with keys of type [test.Level]'
        'tools.jackson.core.TreeNode value'                          | 'has type [tools.jackson.core.TreeNode], which has no Parquet column type'
        '@ParquetField(logicalType = ParquetLogicalType.JSON) int value' | 'sets the logical type JSON, which only text, a map or a type with properties can have'
        '@ParquetField(logicalType = ParquetLogicalType.JSON) byte[] value' | 'sets the logical type JSON, which only text, a map or a type with properties can have'
        '@ParquetField(logicalType = ParquetLogicalType.JSON) List<String> value' | 'sets the logical type JSON, which only text, a map or a type with properties can have'
        '@ParquetField(logicalType = ParquetLogicalType.JSON) PqFile value' | 'sets the logical type JSON, which only text, a map or a type with properties can have'
        '@ParquetField(logicalType = ParquetLogicalType.JSON) TimeUnit value' | 'sets the logical type JSON, which only text, a map or a type with properties can have'
        '@ParquetField(logicalType = ParquetLogicalType.BSON) String value' | 'sets the logical type BSON, which only a byte[] can have'
        '@ParquetField(logicalType = ParquetLogicalType.GEOMETRY) List<byte[]> value' | 'sets the logical type GEOMETRY, which only a byte[] can have'
        '@ParquetField(logicalType = ParquetLogicalType.FLOAT16) double value' | 'sets the logical type FLOAT16, which only a float can have'
        '@ParquetField(crs = "EPSG:3857") byte[] value'              | 'sets a coordinate reference system, which only the logical types GEOMETRY and GEOGRAPHY have'
        '@ParquetField(encoding = ColumnEncoding.PLAIN) PqFile value' | 'sets an encoding or a Bloom filter, which only a column with a single value has'
        'Custom value'                                               | 'is written by the custom serializer [test.TextSerde]'
        'Loop value'                                                 | 'refers back to [test.Loop]'
    }

    void "a type that is written as a single value has no schema"() {
        when:
        schemaOf('Cents', '''
@ParquetSchema
record Cents(@JsonValue long value) {
}
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Cents]: the type is written as the value of a single member (@JsonValue), so it has no columns")
    }

    private static Map<String, Integer> fieldIds(FileSchema schema) {
        Map<String, Integer> ids = [:]
        collect(schema.rootNode, '', ids)
        return ids
    }

    private static void collect(SchemaNode.GroupNode group, String prefix, Map<String, Integer> ids) {
        for (SchemaNode child : group.children()) {
            String path = prefix + child.name()
            if (child.fieldId() != null) {
                ids[path] = child.fieldId()
            }
            if (child instanceof SchemaNode.GroupNode) {
                collect(child, path + '.', ids)
            }
        }
    }
}
