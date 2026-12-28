package io.micronaut.hardwood.docs

import dev.hardwood.HardwoodContext
import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import dev.hardwood.metadata.SortingColumn
import dev.hardwood.metadata.SortingColumn.NullOrder
import dev.hardwood.reader.ParquetFileReader
import dev.hardwood.writer.ParquetFileWriter
import io.micronaut.core.type.Argument
import io.micronaut.hardwood.HardwoodWriterConfiguration
import io.micronaut.hardwood.ParquetSchemaDefinition
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate

@MicronautTest(startApplication = false)
class PersonSchemaTest {

    // tag::inject[]
    @Inject
    lateinit var personSchema: ParquetSchemaDefinition<Person>
    // end::inject[]

    @Inject
    lateinit var hardwoodContext: HardwoodContext

    @Inject
    lateinit var writerConfiguration: HardwoodWriterConfiguration

    @Test
    fun injectsTheGeneratedSchema() {
        assertEquals(Argument.of(Person::class.java), personSchema.type())
        assertSame(PersonParquetSchema.SCHEMA, personSchema.schema())
        assertEquals("""
            message person {
              required int64 id;
              required byte_array name (STRING);
              optional int32 hired (DATE);
              optional group phones (LIST) {
                repeated group list {
                  required byte_array element (STRING);
                }
              }
            }
            """.trimIndent().trim(), personSchema.schema().toString().trim())
    }

    @Test
    fun writesRowsWithTheGeneratedSchema(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        write(path, Person(1, "Ada", LocalDate.of(2026, 1, 5), listOf("555-0100", "555-0101")))

        ParquetFileReader.open(InputFile.of(path)).use { reader ->
            reader.rowReader().use { rows ->
                assertTrue(rows.hasNext())
                rows.next()
                assertEquals(1, rows.getLong("id"))
                assertEquals("Ada", rows.getString("name"))
                assertEquals(LocalDate.of(2026, 1, 5), rows.getDate("hired"))
                assertEquals(listOf("555-0100", "555-0101"), rows.getList("phones")?.strings())
                assertFalse(rows.hasNext())
            }
        }
    }

    @Test
    fun writesNoValueForAPropertyThatIsNull(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")
        write(path, Person(1, "Ada", null, null))

        ParquetFileReader.open(InputFile.of(path)).use { reader ->
            reader.rowReader().use { rows ->
                rows.next()
                assertTrue(rows.isNull("hired"))
                assertTrue(rows.isNull("phones"))
            }
        }
    }

    private fun write(path: Path, person: Person) {
        // tag::write[]
        val schema = PersonParquetSchema.SCHEMA
        ParquetFileWriter.create(OutputFile.of(path), schema).use { writer ->
            val rows = writer.rowWriter()
            rows.writeRow { row ->
                row.setLong(PersonParquetSchema.ID, person.id)
                    .setString(PersonParquetSchema.NAME, person.name)
                    .setDate(PersonParquetSchema.HIRED, person.hired)
                person.phones?.let { numbers ->
                    row.setList(PersonParquetSchema.PHONES) { phones -> numbers.forEach { phones.addString(it) } }
                }
            }
        }
        // end::write[]
    }

    @Test
    fun writesRowsWithTheSharedContextAndConfiguration(@TempDir directory: Path) {
        val path = directory.resolve("people.parquet")

        // tag::configure[]
        val config = personSchema.configure(writerConfiguration.newBuilder())
            .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, NullOrder.NULLS_LAST))
            .build()
        ParquetFileWriter.create(OutputFile.of(path), personSchema.schema(), hardwoodContext, config).use { writer ->
            writer.rowWriter().writeRow { row -> row.setLong(PersonParquetSchema.ID, 1).setString(PersonParquetSchema.NAME, "Ada") }
        }
        // end::configure[]

        ParquetFileReader.open(InputFile.of(path), hardwoodContext).use { reader ->
            assertEquals(1, reader.fileMetaData.numRows())
        }
    }
}
