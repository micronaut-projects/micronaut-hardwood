package io.micronaut.hardwood.docs

import dev.hardwood.{InputFile, OutputFile}
import dev.hardwood.reader.FilterPredicate
import dev.hardwood.writer.RowWriteResult
import io.micronaut.hardwood.serde.{ParquetMapper, ParquetReadOptions}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path
import java.time.LocalDate
import scala.collection.mutable.ListBuffer
import scala.jdk.CollectionConverters.*
import scala.util.Using

@MicronautTest(startApplication = false)
class PersonMapperTest:

  // tag::inject[]
  @Inject
  var parquet: ParquetMapper = scala.compiletime.uninitialized

  // end::inject[]

  @Test
  def writesAndReadsRecords(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    // tag::write[]
    Using.resource(parquet.writer(OutputFile.of(path), classOf[Person])) { people =>
      people.write(Person(1, "Ada", Some(LocalDate.of(2026, 1, 5)), Some(List("555-0100", "555-0101"))))
      people.write(Person(2, "Grace", None, None))
    }
    // end::write[]

    val names = ListBuffer[String]()
    // tag::read[]
    Using.resource(parquet.reader(InputFile.of(path), classOf[Person])) { people =>
      for person <- people.asScala do
        names += person.name
    }
    // end::read[]
    assertEquals(List("Ada", "Grace"), names.toList)

    Using.resource(parquet.reader(InputFile.of(path), classOf[Person])) { people =>
      assertEquals(
        List(
          Person(1, "Ada", Some(LocalDate.of(2026, 1, 5)), Some(List("555-0100", "555-0101"))),
          Person(2, "Grace", None, None)
        ),
        people.asScala.toList
      )
    }

  @Test
  def writesAllRecordsOrNone(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    val employees = List(Person(1, "Ada", None, None), Person(2, "Grace", None, None))
    // tag::writeAll[]
    Using.resource(parquet.writer(OutputFile.of(path), classOf[Person])) { people =>
      people.writeAll(employees.asJava)
    }
    // end::writeAll[]

    // tag::stream[]
    val names = Using.resource(parquet.reader(InputFile.of(path), classOf[PersonName])) { people =>
      people.asScala.map(_.name).toList.sorted
    }
    // end::stream[]
    assertEquals(List("Ada", "Grace"), names)

  @Test
  def readsSeveralFiles(@TempDir directory: Path): Unit =
    val january = directory.resolve("january.parquet")
    val february = directory.resolve("february.parquet")
    Using.resource(parquet.writer(january, classOf[Person])) { people =>
      people.write(Person(1, "Ada", Some(LocalDate.of(2026, 1, 5)), None))
      people.write(Person(2, "Grace", Some(LocalDate.of(2026, 1, 20)), None))
    }
    Using.resource(parquet.writer(february, classOf[Person])) { people =>
      people.write(Person(3, "Alan", Some(LocalDate.of(2026, 2, 2)), None))
    }

    // tag::files[]
    val files = InputFile.ofPaths(january, february)
    val options = ParquetReadOptions.builder()
      .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, LocalDate.of(2026, 1, 15)))
      .build()
    val names = Using.resource(parquet.reader(files, classOf[PersonName], options)) { people =>
      people.asScala.map(_.name).toList
    }
    // end::files[]
    assertEquals(List("Grace", "Alan"), names)

  @Test
  def leavesOutARecordThatDoesNotFit(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    val employees = List(Person(1, "Ada", None, None), Person(2, "Grace", Some(LocalDate.MAX), None))
    val problems = ListBuffer[String]()
    // tag::tryWrite[]
    Using.resource(parquet.writer(OutputFile.of(path), classOf[Person])) { people =>
      for person <- employees do
        people.tryWrite(person) match
          case rejected: RowWriteResult.Rejected => problems += s"${person.id}: ${rejected.fieldPath()}"
          case _ =>
    }
    // end::tryWrite[]

    assertEquals(List("2: hired"), problems.toList)
    Using.resource(parquet.reader(InputFile.of(path), classOf[Person])) { people =>
      assertEquals(employees.take(1), people.asScala.toList)
    }
