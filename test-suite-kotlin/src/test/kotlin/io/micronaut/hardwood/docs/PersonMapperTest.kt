package io.micronaut.hardwood.docs

import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import dev.hardwood.reader.FilterPredicate
import dev.hardwood.writer.RowWriteResult
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.hardwood.serde.ParquetReadOptions
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate

@MicronautTest(startApplication = false)
class PersonMapperTest {

    // tag::inject[]
    @Inject
    lateinit var parquet: ParquetMapper

    // end::inject[]

    @Test
    fun writesAndReadsRecords(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        // tag::write[]
        parquet.writer(OutputFile.of(path), Person::class.java).use { people ->
            people.write(Person(1, "Ada", LocalDate.of(2026, 1, 5), listOf("555-0100", "555-0101")))
            people.write(Person(2, "Grace", null, null))
        }
        // end::write[]

        val names = mutableListOf<String>()
        // tag::read[]
        parquet.reader(InputFile.of(path), Person::class.java).use { people ->
            for (person in people) {
                names.add(person.name)
            }
        }
        // end::read[]
        assertEquals(listOf("Ada", "Grace"), names)
    }

    @Test
    fun writesAllRecordsOrNone(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        val employees = listOf(Person(1, "Ada", null, null), Person(2, "Grace", null, null))
        // tag::writeAll[]
        parquet.writer(OutputFile.of(path), Person::class.java).use { people ->
            people.writeAll(employees)
        }
        // end::writeAll[]

        // tag::stream[]
        val names = parquet.reader(InputFile.of(path), PersonName::class.java).use { people ->
            people.stream().map { it.name }.sorted().toList()
        }
        // end::stream[]
        assertEquals(listOf("Ada", "Grace"), names)
    }

    @Test
    fun readsSeveralFiles(@TempDir directory: Path) {
        val january = directory.resolve("january.parquet")
        val february = directory.resolve("february.parquet")
        parquet.writer(january, Person::class.java).use { people ->
            people.write(Person(1, "Ada", LocalDate.of(2026, 1, 5), null))
            people.write(Person(2, "Grace", LocalDate.of(2026, 1, 20), null))
        }
        parquet.writer(february, Person::class.java).use { people ->
            people.write(Person(3, "Alan", LocalDate.of(2026, 2, 2), null))
        }

        // tag::files[]
        val files = InputFile.ofPaths(january, february)
        val options = ParquetReadOptions.builder()
            .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, LocalDate.of(2026, 1, 15)))
            .build()
        val names = parquet.reader(files, PersonName::class.java, options).use { people ->
            people.map { it.name }
        }
        // end::files[]
        assertEquals(listOf("Grace", "Alan"), names)
    }

    @Test
    fun leavesOutARecordThatDoesNotFit(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        val employees = listOf(Person(1, "Ada", null, null), Person(2, "Grace", LocalDate.MAX, null))
        val problems = mutableListOf<String>()
        // tag::tryWrite[]
        parquet.writer(OutputFile.of(path), Person::class.java).use { people ->
            for (person in employees) {
                val result = people.tryWrite(person)
                if (result is RowWriteResult.Rejected) {
                    problems.add("${person.id}: ${result.fieldPath()}")
                }
            }
        }
        // end::tryWrite[]

        assertEquals(listOf("2: hired"), problems)
        parquet.reader(InputFile.of(path), Person::class.java).use { people ->
            assertEquals(employees.take(1), people.stream().toList())
        }
    }
}
