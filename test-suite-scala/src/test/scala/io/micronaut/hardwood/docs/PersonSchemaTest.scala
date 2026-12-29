package io.micronaut.hardwood.docs

import dev.hardwood.{HardwoodContext, InputFile, OutputFile}
import dev.hardwood.metadata.SortingColumn
import dev.hardwood.metadata.SortingColumn.NullOrder
import dev.hardwood.reader.ParquetFileReader
import dev.hardwood.writer.ParquetFileWriter
import io.micronaut.core.`type`.Argument
import io.micronaut.hardwood.{HardwoodWriterConfiguration, ParquetSchemaDefinition}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.{Inject, Named}
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertSame, assertTrue}
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path
import java.time.LocalDate
import java.util.List as JavaList
import scala.util.Using

object PersonSchemaTest:

  @Named(PersonParquetSchema.ID)
  class IdColumn

@MicronautTest(startApplication = false)
class PersonSchemaTest:

  // tag::inject[]
  @Inject
  var personSchema: ParquetSchemaDefinition[Person] = scala.compiletime.uninitialized
  // end::inject[]

  @Inject
  var hardwoodContext: HardwoodContext = scala.compiletime.uninitialized

  @Inject
  var writerConfiguration: HardwoodWriterConfiguration = scala.compiletime.uninitialized

  @Test
  def injectsTheGeneratedSchema(): Unit =
    assertEquals(Argument.of(classOf[Person]), personSchema.`type`())
    assertSame(PersonParquetSchema.SCHEMA, personSchema.schema())
    assertEquals(
      """message person {
        |  required int64 id;
        |  required byte_array name (STRING);
        |  optional int32 hired (DATE);
        |  optional group phones (LIST) {
        |    repeated group list {
        |      required byte_array element (STRING);
        |    }
        |  }
        |}""".stripMargin,
      personSchema.schema().toString.strip()
    )

  @Test
  def theColumnNamesAreConstants(): Unit =
    assertEquals("id", classOf[PersonSchemaTest.IdColumn].getAnnotation(classOf[Named]).value())

  @Test
  def writesRowsWithTheGeneratedSchema(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    val person = Person(1, "Ada", Some(LocalDate.of(2026, 1, 5)), Some(List("555-0100", "555-0101")))

    // tag::write[]
    val schema = PersonParquetSchema.SCHEMA
    Using.resource(ParquetFileWriter.create(OutputFile.of(path), schema)) { writer =>
      writer.rowWriter().writeRow { row =>
        row.setLong(PersonParquetSchema.ID, person.id)
        row.setString(PersonParquetSchema.NAME, person.name)
        person.hired.foreach(row.setDate(PersonParquetSchema.HIRED, _))
        person.phones.foreach { numbers =>
          row.setList(PersonParquetSchema.PHONES, phones => numbers.foreach(phones.addString))
        }
      }
    }
    // end::write[]

    Using.Manager { use =>
      val rows = use(use(ParquetFileReader.open(InputFile.of(path))).rowReader())
      assertTrue(rows.hasNext)
      rows.next()
      assertEquals(1L, rows.getLong("id"))
      assertEquals("Ada", rows.getString("name"))
      assertEquals(LocalDate.of(2026, 1, 5), rows.getDate("hired"))
      assertEquals(JavaList.of("555-0100", "555-0101"), rows.getList("phones").strings())
      assertFalse(rows.hasNext)
    }.get

  @Test
  def writesRowsWithTheSharedContextAndConfiguration(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")

    // tag::configure[]
    val config = personSchema.configure(writerConfiguration.newBuilder())
      .sortingColumns(SortingColumn.ascending(PersonParquetSchema.ID, NullOrder.NULLS_LAST))
      .build()
    Using.resource(ParquetFileWriter.create(OutputFile.of(path), personSchema.schema(), hardwoodContext, config)) { writer =>
      writer.rowWriter().writeRow { row =>
        row.setLong(PersonParquetSchema.ID, 1).setString(PersonParquetSchema.NAME, "Ada")
      }
    }
    // end::configure[]

    Using.resource(ParquetFileReader.open(InputFile.of(path), hardwoodContext)) { reader =>
      assertEquals(1L, reader.getFileMetaData.numRows())
    }
