package io.micronaut.hardwood.processor

import dev.hardwood.metadata.LogicalType
import dev.hardwood.metadata.PhysicalType
import dev.hardwood.schema.FileSchema
import io.micronaut.core.type.Argument
import io.micronaut.hardwood.ParquetSchemaDefinition
import spock.lang.Unroll

import static dev.hardwood.metadata.LogicalType.TimeUnit.MICROS
import static dev.hardwood.metadata.RepetitionType.OPTIONAL
import static dev.hardwood.metadata.RepetitionType.REQUIRED

class ParquetSchemaVisitorSpec extends AbstractParquetSchemaSpec {

    void "the schema of a flat record matches the handwritten one"() {
        when:
        FileSchema schema = schemaOf('Person', '''
@ParquetSchema("person")
record Person(long id, String name, @Nullable LocalDate hired, @Nullable List<String> phones) {
}
''')

        then:
        schema.toString() == FileSchema.builder("person")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("name", LogicalType.string(), REQUIRED)
            .primitive("hired", LogicalType.date(), OPTIONAL)
            .list("phones", OPTIONAL, e -> e.primitive(LogicalType.string(), REQUIRED))
            .build()
            .toString()
    }

    void "structs, lists and maps nest"() {
        when:
        FileSchema schema = schemaOf('Person', '''
@ParquetSchema
record Person(Address address,
              @Nullable Address previous,
              List<Address> others,
              Map<String, @Nullable Integer> scores,
              Map<Kind, List<Address>> byKind,
              List<List<Integer>> matrix,
              @Nullable List<Map<Long, Address>> deep) {
    enum Kind { HOME, WORK }
}

record Address(String city, @Nullable String zip, List<@Nullable String> lines) {
}
''')
        def address = { s ->
            s.primitive("city", LogicalType.string(), REQUIRED)
                .primitive("zip", LogicalType.string(), OPTIONAL)
                .list("lines", REQUIRED, e -> e.primitive(LogicalType.string(), OPTIONAL))
        }

        then:
        schema.toString() == FileSchema.builder("person")
            .struct("address", REQUIRED, address)
            .struct("previous", OPTIONAL, address)
            .list("others", REQUIRED, e -> e.struct(REQUIRED, address))
            .map("scores", REQUIRED, k -> k.primitive(LogicalType.string()), v -> v.primitive(PhysicalType.INT32, OPTIONAL))
            .map("byKind", REQUIRED, k -> k.primitive(LogicalType.enumType()), v -> v.list(REQUIRED, e -> e.struct(REQUIRED, address)))
            .list("matrix", REQUIRED, e -> e.list(REQUIRED, i -> i.primitive(PhysicalType.INT32, REQUIRED)))
            .list("deep", OPTIONAL, e -> e.map(REQUIRED, k -> k.primitive(PhysicalType.INT64), v -> v.struct(REQUIRED, address)))
            .build()
            .toString()
    }

    @Unroll
    void "#type maps to #annotation"() {
        when:
        FileSchema schema = schemaOf('Holder', """
@ParquetSchema
record Holder($type value) {
    enum Status { ACTIVE, LEFT }
}
""")
        def expected = FileSchema.builder("holder")
        annotation instanceof PhysicalType
            ? expected.primitive("value", (PhysicalType) annotation, repetition)
            : expected.primitive("value", (LogicalType) annotation, repetition)

        then:
        schema.toString() == expected.build().toString()

        where:
        type                 | annotation                          | repetition
        'boolean'            | PhysicalType.BOOLEAN                | REQUIRED
        'byte'               | LogicalType.intType(8, true)        | REQUIRED
        'short'              | LogicalType.intType(16, true)       | REQUIRED
        'int'                | PhysicalType.INT32                  | REQUIRED
        'long'               | PhysicalType.INT64                  | REQUIRED
        'float'              | PhysicalType.FLOAT                  | REQUIRED
        'double'             | PhysicalType.DOUBLE                 | REQUIRED
        'char'               | LogicalType.string()                | REQUIRED
        'Boolean'            | PhysicalType.BOOLEAN                | REQUIRED
        'Integer'            | PhysicalType.INT32                  | REQUIRED
        '@Nullable Integer'  | PhysicalType.INT32                  | OPTIONAL
        '@Nullable Long'     | PhysicalType.INT64                  | OPTIONAL
        'String'             | LogicalType.string()                | REQUIRED
        '@Nullable String'   | LogicalType.string()                | OPTIONAL
        'Status'             | LogicalType.enumType()              | REQUIRED
        'UUID'               | LogicalType.uuid()                  | REQUIRED
        'LocalDate'          | LogicalType.date()                  | REQUIRED
        'LocalTime'          | LogicalType.time(false, MICROS)     | REQUIRED
        'LocalDateTime'      | LogicalType.timestamp(false, MICROS)| REQUIRED
        'Instant'            | LogicalType.timestamp(true, MICROS) | REQUIRED
        'OffsetDateTime'     | LogicalType.timestamp(true, MICROS) | REQUIRED
        'ZonedDateTime'      | LogicalType.timestamp(true, MICROS) | REQUIRED
        'byte[]'             | PhysicalType.BYTE_ARRAY             | REQUIRED
        '@io.micronaut.core.annotation.Nullable byte[]' | PhysicalType.BYTE_ARRAY  | OPTIONAL
        'Optional<String>'   | LogicalType.string()                | OPTIONAL
        'OptionalInt'        | PhysicalType.INT32                  | OPTIONAL
        'OptionalLong'       | PhysicalType.INT64                  | OPTIONAL
        'OptionalDouble'     | PhysicalType.DOUBLE                 | OPTIONAL
    }

    @Unroll
    void "#type maps to a list"() {
        when:
        FileSchema schema = schemaOf('Holder', """
@ParquetSchema
record Holder($type value) {
}
""")

        then:
        schema.toString() == FileSchema.builder("holder").list("value", repetition, element).build().toString()

        where:
        type                       | repetition | element
        'int[]'                    | REQUIRED   | { it.primitive(PhysicalType.INT32, REQUIRED) }
        'String @Nullable []'      | OPTIONAL   | { it.primitive(LogicalType.string(), REQUIRED) }
        'int[][]'                  | REQUIRED   | { it.list(REQUIRED, { i -> i.primitive(PhysicalType.INT32, REQUIRED) }) }
        'Set<UUID>'                | REQUIRED   | { it.primitive(LogicalType.uuid(), REQUIRED) }
        'Collection<byte[]>'       | REQUIRED   | { it.primitive(PhysicalType.BYTE_ARRAY, REQUIRED) }
        'List<? extends Long>'     | REQUIRED   | { it.primitive(PhysicalType.INT64, REQUIRED) }
        'Optional<List<String>>'   | OPTIONAL   | { it.primitive(LogicalType.string(), REQUIRED) }
    }

    void "columns are the properties serialization writes, under the names it writes"() {
        when:
        FileSchema schema = schemaOf('Employee', '''
@Serdeable(naming = SnakeCaseStrategy.class)
@ParquetSchema
class Employee {
    private long employeeId;
    private String name;
    private String password;
    private String secret;
    private Office homeOffice;

    public long getEmployeeId() { return employeeId; }
    public void setEmployeeId(long employeeId) { this.employeeId = employeeId; }
    @JsonProperty("full-name")
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getPassword() { return password; }
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public void setPassword(String password) { this.password = password; }
    @JsonIgnore
    public String getSecret() { return secret; }
    public void setSecret(String secret) { this.secret = secret; }
    public Office getHomeOffice() { return homeOffice; }
    @JsonGetter("tenure")
    public int computeTenure() { return 1; }
    public void setHomeOffice(Office homeOffice) { this.homeOffice = homeOffice; }
}

@Serdeable(naming = KebabCaseStrategy.class)
record Office(String streetName) {
}
''')

        then:
        schema.toString() == FileSchema.builder("employee")
            .primitive("employee_id", PhysicalType.INT64, REQUIRED)
            .primitive("full-name", LogicalType.string(), REQUIRED)
            .struct("home_office", REQUIRED, s -> s.primitive("street-name", LogicalType.string(), REQUIRED))
            .primitive("tenure", PhysicalType.INT32, REQUIRED)
            .build()
            .toString()
    }

    void "a generic type is resolved where it is used"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(Box<Long> count, List<Box<String>> names) {
}

record Box<T>(T value) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .struct("count", REQUIRED, s -> s.primitive("value", PhysicalType.INT64, REQUIRED))
            .list("names", REQUIRED, e -> e.struct(REQUIRED, s -> s.primitive("value", LogicalType.string(), REQUIRED)))
            .build()
            .toString()
    }

    void "the definition is a bean that is looked up by type"() {
        given:
        def context = buildContext('test.Person', source('''
@ParquetSchema
record Person(long id) {
}

@ParquetSchema
record Company(String name) {
}
'''))
        def person = context.classLoader.loadClass('test.Person')

        when:
        ParquetSchemaDefinition<?> definition = context.getBean(Argument.of(ParquetSchemaDefinition, person))

        then:
        definition.type() == Argument.of(person)
        definition.schema().is(definition.getClass().getField("SCHEMA").get(null))
        definition.schema().name == 'person'
        !definition.getClass().isAnnotationPresent(javax.annotation.processing.Generated)

        cleanup:
        context.close()
    }

    void "a nested type does not share its schema class with a type of a similar name"() {
        when:
        def loader = buildClassLoader('test.Outer', source('''
class Outer {
    @ParquetSchema
    record Inner(long id) {
    }
}

@ParquetSchema
record Outer_Inner(String name) {
}
'''))
        FileSchema nested = loader.loadClass('test.Outer$InnerParquetSchema').getField('SCHEMA').get(null)
        FileSchema topLevel = loader.loadClass('test.Outer_InnerParquetSchema').getField('SCHEMA').get(null)

        then:
        nested.name == 'inner'
        nested.rootNode.children()*.name() == ['id']
        topLevel.name == 'outer_Inner'
        topLevel.rootNode.children()*.name() == ['name']
    }

    void "there is a constant with the name of each column"() {
        expect:
        constantsOf('Person', '''
@ParquetSchema
@Serdeable(naming = SnakeCaseStrategy.class)
record Person(long id, String employeeId, @JsonProperty("full name") String name, List<String> phones, Address address,
              @JsonIgnore String secret) {
}

record Address(String city) {
}
''') == [ID: 'id', EMPLOYEE_ID: 'employee_id', NAME: 'full name', PHONES: 'phones', ADDRESS: 'address',
            ADDRESS_CITY: 'address.city']
    }

    void "constants of nested columns have the path of the column"() {
        expect:
        constantsOf('Trip', '''
@ParquetSchema
record Trip(Place from, @Nullable Place to, String fromCity, List<Place> stops, Map<String, Place> hotels, Place[] others) {
}

record Place(@JsonProperty("town") String city, Country country) {
}

record Country(String code) {
}
''') == [
            FROM             : 'from',
            TO               : 'to',
            FROM_CITY        : 'fromCity',
            STOPS            : 'stops',
            HOTELS           : 'hotels',
            OTHERS           : 'others',
            FROM_CITY_       : 'from.town',
            FROM_COUNTRY     : 'from.country',
            FROM_COUNTRY_CODE: 'from.country.code',
            TO_CITY          : 'to.town',
            TO_COUNTRY       : 'to.country',
            TO_COUNTRY_CODE  : 'to.country.code'
        ]
    }

    void "a path that two columns share has no constant"() {
        expect:
        constantsOf('Trip', '''
@ParquetSchema
record Trip(Place from, @JsonProperty("from.city") String origin) {
}

record Place(String city, String country) {
}
''') == [FROM: 'from', ORIGIN: 'from.city', FROM_COUNTRY: 'from.country']
    }

    void "a path that a column shares with a part of a list or map has no constant"() {
        expect:
        constantsOf('Shop', '''
@ParquetSchema
record Shop(Order order) {
}

record Order(List<String> items, @JsonProperty("items.list.element") String item, @JsonProperty("items.list") String list,
             Map<String, Integer> stock, @JsonProperty("stock.key_value.key") String key, @JsonProperty("stock.key") String other) {
}
''') == [ORDER: 'order', ORDER_ITEMS: 'order.items', ORDER_STOCK: 'order.stock', ORDER_OTHER: 'order.stock.key']
    }

    void "constants have names of their own"() {
        expect:
        constantsOf('Entry', '''
@ParquetSchema
record Entry(String schema, String type, String createSchema, String fooBar, String foo_bar, String foo_bar_,
             String a$b, String line2Text, String größe, String __, String $) {
}
''') == [
            SCHEMA_      : 'schema',
            TYPE         : 'type',
            CREATE_SCHEMA: 'createSchema',
            FOO_BAR      : 'fooBar',
            FOO_BAR_     : 'foo_bar',
            FOO_BAR__    : 'foo_bar_',
            'A$B'        : 'a$b',
            LINE2_TEXT   : 'line2Text',
            'GRÖSSE'     : 'größe',
            COLUMN       : '__',
            COLUMN_      : '$'
        ]
    }

    void "constants can be used where Java needs a constant"() {
        expect:
        buildClassLoader('test.Person', source('''
@ParquetSchema
record Person(long id, String name) {
    static int position(String column) {
        return switch (column) {
            case PersonParquetSchema.ID -> 0;
            case PersonParquetSchema.NAME -> 1;
            default -> -1;
        };
    }
}
''')).loadClass('test.Person').getDeclaredMethod('position', String).tap { accessible = true }.invoke(null, 'name') == 1
    }

    void "enums can be the elements of any collection"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(List<Kind> list, Set<@Nullable Kind> set, Kind[] array, Kinds subtype) {
    enum Kind { HOME, WORK }

    static class Kinds extends ArrayList<Kind> {
    }
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .list("list", REQUIRED, e -> e.primitive(LogicalType.enumType(), REQUIRED))
            .list("set", REQUIRED, e -> e.primitive(LogicalType.enumType(), OPTIONAL))
            .list("array", REQUIRED, e -> e.primitive(LogicalType.enumType(), REQUIRED))
            .list("subtype", REQUIRED, e -> e.primitive(LogicalType.enumType(), REQUIRED))
            .build()
            .toString()
    }

    void "a property that belongs to a view is optional"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(long id, @JsonView(Internal.class) long internal, Restricted restricted) {
    interface Internal {
    }

    @JsonView(Internal.class)
    record Restricted(int count) {
    }
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("internal", PhysicalType.INT64, OPTIONAL)
            .struct("restricted", REQUIRED, s -> s.primitive("count", PhysicalType.INT32, OPTIONAL))
            .build()
            .toString()
    }

    @Unroll
    void "a type with a naming strategy refers to a property by its explicit name with #naming and #annotation"() {
        when: "the type is the root and a nested type"
        FileSchema schema = schemaOf('Holder', """
@ParquetSchema
@Serdeable(naming = SnakeCaseStrategy.class)
$annotation
record Holder($naming("home_city") String homeCity, String zipCode) {
}
""")
        FileSchema nested = schemaOf('Outer', """
@ParquetSchema
record Outer(Inner inner) {
}

@Serdeable(naming = SnakeCaseStrategy.class)
$annotation
record Inner($naming("home_city") String homeCity, String zipCode) {
}
""")

        then:
        schema.rootNode.children()*.name() == columns
        nested.rootNode.children().first().children()*.name() == columns

        where:
        [naming, [annotation, columns]] << [
            ['@JsonProperty', '@jakarta.json.bind.annotation.JsonbProperty'],
            [
                ['@JsonIncludeProperties("home_city")', ['home_city']],
                ['@JsonIncludeProperties("zipCode")', ['zip_code']],
                ['@JsonIgnoreProperties("home_city")', ['zip_code']],
                ['@JsonIgnoreProperties("homeCity")', ['home_city', 'zip_code']],
                ['@JsonIgnoreProperties("zip_code")', ['home_city', 'zip_code']]
            ]
        ].combinations()
    }

    @Unroll
    void "the properties that a type from another module excludes have no column: #type"() {
        when: "a type that serialization does not visit in this compilation"
        FileSchema schema = schemaOf('Holder', """
@ParquetSchema
record Holder(io.micronaut.hardwood.processor.CompiledTypes.$type inner) {
}
""")

        then:
        schema.rootNode.children().first().children()*.name() == columns

        where:
        type                   | columns
        'IncludedExplicitName' | ['city']
        'IgnoredExplicitName'  | ['city']
        'IncludedJavaName'     | ['home_city']
    }

    @Unroll
    void "#component fails the compilation"() {
        when:
        schemaOf('Holder', """
@ParquetSchema
record Holder($component) {
}

record Node(String name, List<Node> children) {
}

record Address(String city, Object geo) {
}

record Empty() {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: $message")

        where:
        component                      | message
        'Object value'                 | 'property [value] has type [java.lang.Object], which has no Parquet column type'
        'List value'                   | 'property [value] has type [java.lang.Object], which has no Parquet column type'
        'Thread value'                 | 'property [value] has type [java.lang.Thread], which has no Parquet column type'
        'List<Address> addresses'      | 'property [addresses.geo] has type [java.lang.Object], which has no Parquet column type'
        'Node node'                    | 'property [node.children] refers back to [test.Node]'
        'Empty empty'                  | 'property [empty] has type [test.Empty], which has no properties to write'
        'Map<Address, String> value'   | 'property [value] is a map with keys of type [test.Address]'
        'Optional<Optional<String>> value' | 'property [value] is an optional of an optional'
        'Optional<OptionalInt> value'  | 'property [value] is an optional of an optional'
    }

    @Unroll
    void "a generic type fails the compilation: #type"() {
        when:
        schemaOf('Holder', """
@ParquetSchema
$type {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: the type is generic, so its columns depend on the type arguments. Declare a ParquetSchemaDefinition bean for each type that is written")

        where:
        type << ['record Holder<T>(T value)', 'record Holder<T extends Number>(int count)']
    }

    void "a finite nesting of a generic type is not recursive"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(Box<Box<String>> value, List<List<Box<Integer>>> list) {
}

record Box<T>(T value) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .struct("value", REQUIRED, s -> s.struct("value", REQUIRED, i -> i.primitive("value", LogicalType.string(), REQUIRED)))
            .list("list", REQUIRED, e -> e.list(REQUIRED, i -> i.struct(REQUIRED, s -> s.primitive("value", PhysicalType.INT32, REQUIRED))))
            .build()
            .toString()
    }

    void "properties that a nested type ignores have no column"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(A a, B b, C c, D d, E e, Skipped skipped) {
}

@JsonIgnoreProperties("secret")
record A(String city, String secret) {
}

@JsonIncludeProperties("city")
record B(String city, String secret) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record C(String city) {
}

// A type refers to a renamed property by its new name
@JsonIgnoreProperties({"secret", "town"})
record D(@JsonProperty("city") String town, @JsonProperty("secret") String other) {
}

@Serdeable(naming = SnakeCaseStrategy.class)
@JsonIncludeProperties("homeCity")
record E(String homeCity, String secret) {
}

@JsonIgnoreType
record Skipped(String city) {
}
''')
        def city = { it.primitive("city", LogicalType.string(), REQUIRED) }

        then:
        schema.toString() == FileSchema.builder("holder")
            .struct("a", REQUIRED, city)
            .struct("b", REQUIRED, city)
            .struct("c", REQUIRED, city)
            .struct("d", REQUIRED, city)
            .struct("e", REQUIRED, { it.primitive("home_city", LogicalType.string(), REQUIRED) })
            .build()
            .toString()
    }

    void "a column is optional when the inclusion rule can leave out its value"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
@JsonInclude(JsonInclude.Include.NON_EMPTY)
record Holder(String name,
              int count,
              List<String> tags,
              @JsonInclude(JsonInclude.Include.ALWAYS) String always,
              @JsonInclude(JsonInclude.Include.NON_NULL) String nonNull,
              @JsonInclude(JsonInclude.Include.NON_DEFAULT) int nonDefault) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .primitive("name", LogicalType.string(), OPTIONAL)
            .primitive("count", PhysicalType.INT32, REQUIRED)
            .list("tags", OPTIONAL, e -> e.primitive(LogicalType.string(), REQUIRED))
            .primitive("always", LogicalType.string(), REQUIRED)
            .primitive("nonNull", LogicalType.string(), REQUIRED)
            .primitive("nonDefault", PhysicalType.INT32, OPTIONAL)
            .build()
            .toString()
    }

    void "a format applies to text and does not change a date or time column"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@ParquetSchema
record Holder(@JsonFormat(pattern = "dd/MM/yyyy") LocalDate date, @JsonFormat(shape = JsonFormat.Shape.STRING) Instant time) {
}
''')

        then:
        schema.toString() == FileSchema.builder("holder")
            .primitive("date", LogicalType.date(), REQUIRED)
            .primitive("time", LogicalType.timestamp(true, MICROS), REQUIRED)
            .build()
            .toString()
    }

    @Unroll
    void "[#component] is not written as one value per property and fails the compilation"() {
        when:
        schemaOf('Holder', """
@ParquetSchema
record Holder($component) {
}

record Address(String city, String secret) {
}

class Tree extends ArrayList<Tree> {
}

class Lookup extends HashMap<String, Lookup> {
}

record Grow<T>(@Nullable Grow<List<T>> next) {
}

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(@JsonSubTypes.Type(value = Dog.class, name = "dog"))
interface Animal {
    String getName();
}

record Dog(String name) implements Animal {
    public String getName() { return name; }
}

record Amount(@JsonValue long cents) {
}

enum Level {
    LOW, HIGH;
    @JsonValue
    public int code() { return ordinal(); }
}

class Dynamic {
    public String getName() { return "a"; }
    @JsonAnyGetter
    public Map<String, String> others() { return Map.of(); }
}

@Serdeable.Serializable(using = MoneySerde.class)
record Money(long cents) {
}

class MoneySerde implements io.micronaut.serde.Serde<Money> {
    public void serialize(io.micronaut.serde.Encoder encoder, EncoderContext context, io.micronaut.core.type.Argument<? extends Money> type, Money value) {
    }
    public Money deserialize(io.micronaut.serde.Decoder decoder, DecoderContext context, io.micronaut.core.type.Argument<? super Money> type) {
        return new Money(1);
    }
}

@Serdeable.Serializable(using = TagsSerde.class)
class Tags extends ArrayList<String> {
}

class TagsSerde implements io.micronaut.serde.Serializer<Tags> {
    public void serialize(io.micronaut.serde.Encoder encoder, EncoderContext context, io.micronaut.core.type.Argument<? extends Tags> type, Tags value) {
    }
}

@JsonRootName("wrapped")
record Wrapped(String name) {
}

@JsonFormat(shape = JsonFormat.Shape.ARRAY)
record Point(int x, int y) {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: property [value] $message")

        where:
        component                                          | message
        '@JsonUnwrapped Address value'                     | 'is unwrapped into its parent (@JsonUnwrapped)'
        '@JsonIgnoreProperties("secret") Address value'    | 'selects properties of its type for this property only'
        '@JsonIncludeProperties("city") Address value'     | 'selects properties of its type for this property only'
        'Tree value'                                       | 'refers back to [test.Tree]'
        'Lookup value'                                     | 'refers back to [test.Lookup]'
        'Map<String[], Integer> value'                     | 'is a map with keys of type [java.lang.String[]]'
        'Animal value'                                     | 'is written with a type discriminator'
        'Dog value'                                        | 'is written with a type discriminator'
        'Dynamic value'                                    | 'has dynamic properties (@JsonAnyGetter)'
        'Money value'                                      | 'is written by the custom serializer [test.MoneySerde]'
        'Tags value'                                       | 'is written by the custom serializer [test.TagsSerde]'
        'Wrapped value'                                    | 'is written inside a wrapper object (@JsonRootName)'
        'Point value'                                      | 'is written in the shape ARRAY'
        '@JsonFormat(shape = JsonFormat.Shape.STRING) int value' | 'has a format (@JsonFormat)'
        '@JsonFormat(with = JsonFormat.Feature.WRITE_SINGLE_ELEM_ARRAYS_UNWRAPPED) List<String> value' | 'is written without a list'
    }

    void "a type whose arguments grow at each level fails the compilation"() {
        when:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(Grow<String> value) {
}

record Grow<T>(@Nullable Grow<List<T>> next) {
}
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: property [value.next")
    }

    void "two properties with one column name fail the compilation"() {
        when:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(String name, @JsonProperty("name") String other) {
}
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains("property [other] has the column name [name], which another property has too")
    }

    @Unroll
    void "invalid target type fails compilation: #label"() {
        when:
        buildClassLoader("test.$target", source(code))

        then:
        def e = thrown(RuntimeException)
        e.message.contains(expected)

        where:
        label                            | target        | code                                                                                                    | expected
        'enum with getter'               | 'Kind'        | '@ParquetSchema enum Kind { A; public int getCode() { return ordinal(); } }'                            | 'an enum is written as a single value'
        'interface'                      | 'Shape'       | '@ParquetSchema interface Shape { String getName(); }'                                                  | 'the type is abstract or an interface'
        'abstract class'                 | 'Base'        | '@ParquetSchema abstract class Base { public String getName() { return "a"; } }'                        | 'the type is abstract or an interface'
        'non-static inner class'         | 'Outer'       | 'class Outer { @ParquetSchema class Inner { public String getName() { return "a"; } } }'                | 'the type is a non-static inner class'
        'nested in private outer class'  | 'Outer'       | 'class Outer { private static class Secret { @ParquetSchema public record Inner(String name) {} } }'    | 'the type or an enclosing type is private'
    }

    void "excluded property with custom naming strategy does not fail compilation"() {
        when:
        FileSchema schema = schemaOf('Holder', '''
@Serdeable(naming = CustomStrategy.class)
@JsonIgnoreProperties("ignored")
@ParquetSchema
record Holder(@JsonProperty("id") long id, String ignored) {
}

class CustomStrategy implements PropertyNamingStrategy {
    @Override
    public String translate(io.micronaut.core.annotation.AnnotatedElement element) {
        return element.getName();
    }
}
''')

        then:
        schema.rootNode.children()*.name() == ['id']
    }

    void "empty column name fails compilation"() {
        when:
        schemaOf('Holder', '''
@ParquetSchema
record Holder(@JsonProperty("") String name) {
}
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains("has an empty column name")
    }
}
