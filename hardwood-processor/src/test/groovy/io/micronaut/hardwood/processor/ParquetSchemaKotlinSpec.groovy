package io.micronaut.hardwood.processor

import dev.hardwood.metadata.LogicalType
import dev.hardwood.metadata.PhysicalType
import dev.hardwood.schema.FileSchema
import dev.hardwood.writer.ColumnEncoding
import dev.hardwood.writer.WriterConfig
import io.micronaut.annotation.processing.test.AbstractKotlinCompilerSpec
import io.micronaut.hardwood.ParquetSchemaDefinition

import static dev.hardwood.metadata.RepetitionType.OPTIONAL
import static dev.hardwood.metadata.RepetitionType.REQUIRED

class ParquetSchemaKotlinSpec extends AbstractKotlinCompilerSpec {

    void "nested structs, lists and maps of a data class"() {
        when:
        def context = buildContext('''
package test

import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class Person(
    val id: Long,
    val age: Int?,
    val kind: Kind,
    val phones: List<String>?,
    val address: Address,
    val others: List<Address?>,
    val scores: Map<String, List<Int>>,
    val byKind: Map<Kind, Address>
)

data class Address(val city: String, val zip: String?)

enum class Kind { HOME, WORK }
''')
        def definition = context.getBeansOfType(ParquetSchemaDefinition).first()
        def address = { s ->
            s.primitive("city", LogicalType.string(), REQUIRED)
                .primitive("zip", LogicalType.string(), OPTIONAL)
        }

        then:
        definition.type().type == context.classLoader.loadClass('test.Person')
        definition.schema().toString() == FileSchema.builder("person")
            .primitive("id", PhysicalType.INT64, REQUIRED)
            .primitive("age", PhysicalType.INT32, OPTIONAL)
            .primitive("kind", LogicalType.enumType(), REQUIRED)
            .list("phones", OPTIONAL, e -> e.primitive(LogicalType.string(), REQUIRED))
            .struct("address", REQUIRED, address)
            .list("others", REQUIRED, e -> e.struct(OPTIONAL, address))
            .map("scores", REQUIRED, k -> k.primitive(LogicalType.string()), v -> v.list(REQUIRED, e -> e.primitive(PhysicalType.INT32, REQUIRED)))
            .map("byKind", REQUIRED, k -> k.primitive(LogicalType.enumType()), v -> v.struct(REQUIRED, address))
            .build()
            .toString()

        cleanup:
        context?.close()
    }

    void "constants with the column names of a data class"() {
        when:
        def context = buildContext('''
package test

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class Person(
    val id: Long,
    @JsonProperty("full_name") val name: String,
    val schema: String,
    val type: String,
    val `is new`: Boolean,
    val `2nd`: String,
    val home: Address,
    @JsonProperty("the name that \\$people use for the city where they live, which is too long for one line of source") val city: String,
    @JsonProperty("first\\nlast \\"\\\\ \\\$x") val lines: String
)

data class Address(@JsonProperty("the $ \\"town\\"") val city: String)

annotation class Named(val value: String)

@Named(PersonParquetSchema.ID)
object Columns {
    const val HOME = PersonParquetSchema.HOME_CITY
    const val CITY = PersonParquetSchema.CITY
    const val LINES = PersonParquetSchema.LINES

    @JvmStatic
    fun names() = listOf(
        PersonParquetSchema.ID,
        PersonParquetSchema.NAME,
        PersonParquetSchema.SCHEMA_,
        PersonParquetSchema.TYPE,
        PersonParquetSchema.IS_NEW,
        PersonParquetSchema._2ND,
        HOME,
        CITY,
        LINES
    )
}
''')

        then:
        context.classLoader.loadClass('test.Columns').names() == [
            'id', 'full_name', 'schema', 'type', 'is new', '2nd', 'home.the $ "town"',
            'the name that $people use for the city where they live, which is too long for one line of source',
            'first\nlast "\\ $x'
        ]
        context.classLoader.loadClass('test.Columns').annotations.find { it.annotationType().simpleName == 'Named' }.value() == 'id'

        cleanup:
        context?.close()
    }

    void "constants of a class called String and of names that look like constants"() {
        when:
        def context = buildContext('''
package test

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class String(
    val id: Long,
    @JsonProperty("first\\nval ID: String = \\"column0\\"") val name: Int
)

annotation class Named(val value: kotlin.String)

@Named(StringParquetSchema.ID)
object Columns {
    const val NAME = StringParquetSchema.NAME

    @JvmStatic
    fun names() = listOf(StringParquetSchema.ID, NAME)
}
''')
        def schema = context.getBeansOfType(ParquetSchemaDefinition).first().schema()

        then:
        context.classLoader.loadClass('test.Columns').names() == ['id', 'first\nval ID: String = "column0"']
        context.classLoader.loadClass('test.Columns').annotations.find { it.annotationType().simpleName == 'Named' }.value() == 'id'
        (0..<schema.columnCount).collect { schema.getColumn(it).name() } == ['id', 'first\nval ID: String = "column0"']

        cleanup:
        context?.close()
    }

    void "a constant does not take the name of the class"() {
        when:
        def context = buildContext('''
package test

import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class URL(val url: String, val id: Long) {
    @ParquetSchema
    data class ID(val url: String, val id: Long)
}

object Columns {
    @JvmStatic
    fun names() = listOf(URLParquetSchema.URL_, URLParquetSchema.ID, `URL$IDParquetSchema`.URL_, `URL$IDParquetSchema`.ID_)
}
''')

        then:
        context.classLoader.loadClass('test.Columns').names() == ['url', 'id', 'url', 'id']
        context.getBeansOfType(ParquetSchemaDefinition)*.type()*.type*.simpleName as Set == ['URL', 'ID'] as Set

        cleanup:
        context?.close()
    }

    void "the fields of the generated class do not hide a class called type"() {
        when:
        def context = buildContext('''
package test

import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class type(val id: Long) {
    @ParquetSchema
    data class Inner(val type: String)
}
''')

        then:
        context.getBeansOfType(ParquetSchemaDefinition)*.type()*.type*.simpleName as Set == ['type', 'Inner'] as Set

        cleanup:
        context?.close()
    }

    void "encodings and Bloom filters of a data class"() {
        when:
        def context = buildContext('''
package test

import dev.hardwood.writer.ColumnEncoding
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
data class Reading(
    @ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED, bloomFilter = true) val id: Long,
    val values: List<@ParquetField(encoding = ColumnEncoding.ALP) Double>
)
''')
        def config = context.getBeansOfType(ParquetSchemaDefinition).first().configure(WriterConfig.builder()).build()

        then:
        config.columnEncodings() == ['id': ColumnEncoding.DELTA_BINARY_PACKED, 'values.list.element': ColumnEncoding.ALP]
        config.bloomFilters().keySet() == ['id'] as Set

        cleanup:
        context?.close()
    }

    void "logical types and file references of a data class"() {
        when:
        def context = buildContext('''
package test

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetLogicalType
import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.json.tree.JsonNode

@ParquetSchema
data class Place(
    @ParquetField(logicalType = ParquetLogicalType.GEOMETRY, crs = "EPSG:3857") val shape: ByteArray,
    @ParquetField(logicalType = ParquetLogicalType.GEOGRAPHY) val area: ByteArray?,
    @ParquetField(logicalType = ParquetLogicalType.BSON) val document: ByteArray,
    @ParquetField(logicalType = ParquetLogicalType.JSON) val details: Map<String, Any?>,
    val tree: JsonNode?,
    @ParquetField(logicalType = ParquetLogicalType.FLOAT16) val weight: Float,
    @ParquetField(logicalType = ParquetLogicalType.FLOAT16, dimensions = 3) val embedding: FloatArray,
    @ParquetField(fieldId = 4) val photo: PqFile,
    val scores: FloatArray?,
    val more: List<PqFile>,
    val named: Map<String, PqFile>
)
''')
        def schema = context.getBeansOfType(ParquetSchemaDefinition).first().schema().toString()
        def expected = FileSchema.builder("place")
            .primitive("shape", LogicalType.geometry('EPSG:3857'), REQUIRED)
            .primitive("area", LogicalType.geography(null, null), OPTIONAL)
            .primitive("document", LogicalType.bson(), REQUIRED)
            .primitive("details", LogicalType.json(), REQUIRED)
            .primitive("tree", LogicalType.json(), OPTIONAL)
            .primitive("weight", LogicalType.float16(), REQUIRED)
            .finiteVector("embedding", REQUIRED, 3, e -> e.primitive(LogicalType.float16()))
            .file("photo", REQUIRED, g -> g.fieldId(4))
            .list("scores", OPTIONAL, e -> e.primitive(PhysicalType.FLOAT, REQUIRED))
            .list("more", REQUIRED, e -> e.file(REQUIRED))
            .map("named", REQUIRED, k -> k.primitive(LogicalType.string()), v -> v.file(REQUIRED))
            .build()
            .toString()

        then:
        schema == expected

        cleanup:
        context?.close()
    }
}
