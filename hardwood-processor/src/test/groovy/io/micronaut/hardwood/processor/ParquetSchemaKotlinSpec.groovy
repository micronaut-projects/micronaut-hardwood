package io.micronaut.hardwood.processor

import dev.hardwood.metadata.LogicalType
import dev.hardwood.metadata.PhysicalType
import dev.hardwood.schema.FileSchema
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
}
