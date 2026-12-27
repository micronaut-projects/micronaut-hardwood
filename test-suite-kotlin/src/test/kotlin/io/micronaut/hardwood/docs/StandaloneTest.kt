package io.micronaut.hardwood.docs

import io.micronaut.hardwood.serde.ParquetMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class StandaloneTest {

    @Test
    fun theDefaultMapper(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        // tag::default[]
        val parquet = ParquetMapper.getDefault()
        parquet.writer(path, Person::class.java).use { people ->
            people.write(Person(1, "Ada", null, null))
        }
        // end::default[]

        assertEquals(listOf(Person(1, "Ada", null, null)), parquet.reader(path, Person::class.java).use { it.toList() })
    }

    @Test
    fun aMapperWithAConfiguration(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        val employees = listOf(Person(1, "Ada", null, null), Person(2, "Grace", null, null))
        // tag::create[]
        val configuration = mapOf("micronaut.hardwood.threads" to 2)
        ParquetMapper.create(configuration, "com.example.parquet").use { parquet ->
            parquet.writer(path, Person::class.java).use { people ->
                people.writeAll(employees)
            }
        }
        // end::create[]

        assertEquals(employees, ParquetMapper.getDefault().reader(path, Person::class.java).use { it.toList() })
    }
}
