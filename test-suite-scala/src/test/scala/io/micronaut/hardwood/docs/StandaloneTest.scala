package io.micronaut.hardwood.docs

import io.micronaut.hardwood.serde.ParquetMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Using

class StandaloneTest:

  @Test
  def theDefaultMapper(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    // tag::default[]
    val parquet = ParquetMapper.getDefault()
    Using.resource(parquet.writer(path, classOf[Person])) { people =>
      people.write(Person(1, "Ada", None, None))
    }
    // end::default[]

    assertEquals(List(Person(1, "Ada", None, None)), Using.resource(parquet.reader(path, classOf[Person]))(_.asScala.toList))

  @Test
  def aMapperWithAConfiguration(@TempDir directory: Path): Unit =
    val path = directory.resolve("people.parquet")
    val employees = List(Person(1, "Ada", None, None), Person(2, "Grace", None, None))
    // tag::create[]
    val configuration = Map[String, Object]("micronaut.hardwood.threads" -> Int.box(2)).asJava
    Using.resource(ParquetMapper.create(configuration, "com.example.parquet")) { parquet =>
      Using.resource(parquet.writer(path, classOf[Person])) { people =>
        people.writeAll(employees.asJava)
      }
    }
    // end::create[]

    assertEquals(employees, Using.resource(ParquetMapper.getDefault().reader(path, classOf[Person]))(_.asScala.toList))
