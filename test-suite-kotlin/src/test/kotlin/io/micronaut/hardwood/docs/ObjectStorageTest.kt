package io.micronaut.hardwood.docs

import io.micronaut.context.annotation.Property
import io.micronaut.hardwood.objectstorage.ParquetObjectStorage
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Named
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@Property(name = "micronaut.object-storage.local.people.enabled", value = "true")
@MicronautTest(startApplication = false)
class ObjectStorageTest {

    // tag::inject[]
    @Inject
    lateinit var parquet: ParquetMapper

    @Inject
    @Named("people")
    lateinit var storage: ParquetObjectStorage

    // end::inject[]

    @Test
    fun writesAndReadsAnObject() {
        // tag::write[]
        parquet.writer(storage.outputFile("2026/people.parquet"), Person::class.java).use { people ->
            people.write(Person(1, "Ada", null, null))
            people.write(Person(2, "Grace", null, null))
        }
        // end::write[]

        val names = mutableListOf<String>()
        // tag::read[]
        parquet.reader(storage.inputFile("2026/people.parquet"), PersonName::class.java).use { people ->
            for (person in people) {
                names.add(person.name)
            }
        }
        // end::read[]
        assertEquals(listOf("Ada", "Grace"), names)
    }
}
