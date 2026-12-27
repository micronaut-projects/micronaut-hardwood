package io.micronaut.hardwood.processor

import dev.hardwood.OutputFile
import dev.hardwood.schema.FileSchema
import dev.hardwood.writer.ParquetFileWriter
import dev.hardwood.writer.WriterConfig
import io.micronaut.hardwood.ParquetSchemaDefinition
import spock.lang.Unroll

import static dev.hardwood.writer.ColumnEncoding.ALP
import static dev.hardwood.writer.ColumnEncoding.AUTO
import static dev.hardwood.writer.ColumnEncoding.BYTE_STREAM_SPLIT
import static dev.hardwood.writer.ColumnEncoding.DELTA_BINARY_PACKED
import static dev.hardwood.writer.ColumnEncoding.DELTA_BYTE_ARRAY
import static dev.hardwood.writer.ColumnEncoding.PLAIN

class ParquetStorageSpec extends AbstractParquetSchemaSpec {

    void "encodings and Bloom filters apply to the leaves of a schema"() {
        when:
        WriterConfig config = configOf('''
@ParquetSchema
record Holder(@ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED, bloomFilter = true) long id,
              @ParquetField(bloomFilter = true) UUID key,
              Address home,
              List<Address> addresses,
              Map<@ParquetField(bloomFilter = true) String, @ParquetField(encoding = ColumnEncoding.ALP) Double> scores,
              Optional<@ParquetField(encoding = ColumnEncoding.PLAIN) String> nickname,
              @ParquetField(encoding = ColumnEncoding.AUTO) String automatic,
              @ParquetField(bloomFilter = false) String none,
              @ParquetField(encoding = ColumnEncoding.PLAIN) byte[] data,
              @ParquetField(encoding = ColumnEncoding.PLAIN) Code code,
              String plain) {
}

record Address(@ParquetField(encoding = ColumnEncoding.DELTA_BYTE_ARRAY) String street, String city) {
}

record Code(@JsonValue String value) {
}
''')

        then:
        config.columnEncodings() == [
            'id'                                 : DELTA_BINARY_PACKED,
            'home.street'                        : DELTA_BYTE_ARRAY,
            'addresses.list.element.street'      : DELTA_BYTE_ARRAY,
            'scores.key_value.value'             : ALP,
            'nickname'                           : PLAIN,
            'data'                               : PLAIN,
            'code'                               : PLAIN
        ]
        config.bloomFilters().keySet() == ['id', 'key', 'scores.key_value.key'] as Set
    }

    void "the elements of arrays, lists and vectors can have an encoding"() {
        expect:
        configOf('''
@ParquetSchema
record Holder(@ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED) long[] array,
              @ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED) long[][] nested,
              List<@ParquetField(encoding = ColumnEncoding.PLAIN) Long> list,
              @ParquetField(dimensions = 3, encoding = ColumnEncoding.BYTE_STREAM_SPLIT) float[] vector,
              @ParquetField(dimensions = 3) List<@ParquetField(encoding = ColumnEncoding.ALP) Float> boxed) {
}
''').columnEncodings() == [
            'array.list.element'              : DELTA_BINARY_PACKED,
            'nested.list.element.list.element': DELTA_BINARY_PACKED,
            'list.list.element'               : PLAIN,
            'vector.list.element'             : BYTE_STREAM_SPLIT,
            'boxed.list.element'              : ALP
        ]
    }

    void "nothing is generated for a type that is stored in the default way"() {
        when:
        Class<?> definition = definitionOf('''
@ParquetSchema
record Holder(@ParquetField(fieldId = 1) long id) {
}
''')

        then:
        !definition.declaredMethods*.name.contains('configure')
    }

    void "AUTO encoding is treated as default and does not emit configure"() {
        when:
        Class<?> definition = definitionOf('''
@ParquetSchema
record Holder(@ParquetField(encoding = ColumnEncoding.AUTO) long id,
              @ParquetField(encoding = ColumnEncoding.AUTO) Address address) {
}

record Address(String city) {
}
''')

        then:
        !definition.declaredMethods*.name.contains('configure')
    }

    @Unroll
    void "a column with the path of a nested one cannot have an encoding: #outer, #inner"() {
        when:
        definitionOf("""
@ParquetSchema
record Holder(@JsonProperty("home.id") $outer long flat, Home home) {
}

record Home($inner long id) {
}
""")

        then:
        RuntimeException e = thrown()
        e.message.contains('Cannot generate the Parquet schema of [test.Holder]: there are two columns with the path [home.id], so neither can have an encoding or a Bloom filter')

        where:
        outer                              | inner
        '@ParquetField(bloomFilter = true)' | ''
        ''                                 | '@ParquetField(encoding = ColumnEncoding.PLAIN)'
    }

    @Unroll
    void "a column with the path of the group inside #type cannot have a Bloom filter"() {
        when:
        definitionOf("""
@ParquetSchema
record Holder(@JsonProperty("items.$group") @ParquetField(bloomFilter = true) long flat, $type items) {
}
""")

        then:
        RuntimeException e = thrown()
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: there are two columns with the path [items.$group], so neither can have an encoding or a Bloom filter")

        where:
        type                                  | group
        'List<String>'                        | 'list'
        '@ParquetField(dimensions = 3) float[]' | 'list'
        'Map<String, Long>'                   | 'key_value'
        'dev.hardwood.row.PqFile'             | 'uri'
        'dev.hardwood.row.PqFile'             | 'inline'
    }

    void "a column with the path of a nested one can be stored in the default way"() {
        expect:
        definitionOf('''
@ParquetSchema
record Holder(@JsonProperty("home.id") long flat, Home home) {
}

record Home(long id) {
}
''') != null
    }

    @Unroll
    void "#component does not compile"() {
        when:
        definitionOf("""
@ParquetSchema
record Holder($component) {
}

record Address(String city) {
}
""")

        then:
        RuntimeException e = thrown()
        e.message.contains("Cannot generate the Parquet schema of [test.Holder]: property [value] $reason")

        where:
        component                                                                    | reason
        '@ParquetField(encoding = ColumnEncoding.ALP) long value'                    | 'sets the encoding ALP, which its column type does not support'
        '@ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED) UUID value'    | 'sets the encoding DELTA_BINARY_PACKED, which its column type does not support'
        'List<@ParquetField(encoding = ColumnEncoding.ALP) String> value'            | 'sets the encoding ALP, which its column type does not support'
        'Map<@ParquetField(encoding = ColumnEncoding.ALP) String, String> value'     | 'sets the encoding ALP, which its column type does not support'
        '@ParquetField(bloomFilter = true) boolean value'                            | 'sets a Bloom filter, which its column type does not support'
        '@ParquetField(bloomFilter = true, dimensions = 2) boolean[] value'          | 'sets a Bloom filter, which its column type does not support'
        '@ParquetField(bloomFilter = true) Address value'                            | 'sets an encoding or a Bloom filter, which only a column with a single value has'
        '@ParquetField(encoding = ColumnEncoding.PLAIN) List<String> value'          | 'sets an encoding or a Bloom filter, which only a column with a single value has'
        '@ParquetField(encoding = ColumnEncoding.PLAIN) Map<String, String> value'   | 'sets an encoding or a Bloom filter, which only a column with a single value has'
    }

    /**
     * The configuration that the generated definition makes, after a writer has accepted it for the schema.
     */
    private WriterConfig configOf(String source) {
        ParquetSchemaDefinition<?> definition = definitionOf(source).getDeclaredConstructor().newInstance() as ParquetSchemaDefinition<?>
        FileSchema schema = definition.schema()
        WriterConfig config = definition.configure(WriterConfig.builder()).build()
        ParquetFileWriter.create(OutputFile.inMemory(), schema, config).abort()
        config
    }

    private Class<?> definitionOf(String types) {
        buildClassLoader('test.Holder', source("import dev.hardwood.writer.ColumnEncoding;\n$types")).loadClass('test.HolderParquetSchema')
    }
}
