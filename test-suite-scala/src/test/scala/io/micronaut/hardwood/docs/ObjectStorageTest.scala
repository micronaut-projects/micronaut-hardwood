package io.micronaut.hardwood.docs

import io.micronaut.context.annotation.Property
import io.micronaut.hardwood.objectstorage.ParquetObjectStorage
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.{Inject, Named}
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

import scala.collection.mutable.ListBuffer
import scala.jdk.CollectionConverters.*
import scala.util.Using

@Property(name = "micronaut.object-storage.local.people.enabled", value = "true")
@MicronautTest(startApplication = false)
class ObjectStorageTest:

  // tag::inject[]
  @Inject
  var parquet: ParquetMapper = scala.compiletime.uninitialized

  @Inject
  @Named("people")
  var storage: ParquetObjectStorage = scala.compiletime.uninitialized

  // end::inject[]

  @Test
  def writesAndReadsAnObject(): Unit =
    // tag::write[]
    Using.resource(parquet.writer(storage.outputFile("2026/people.parquet"), classOf[Person])) { people =>
      people.write(Person(1, "Ada", None, None))
      people.write(Person(2, "Grace", None, None))
    }
    // end::write[]

    val names = ListBuffer[String]()
    // tag::read[]
    Using.resource(parquet.reader(storage.inputFile("2026/people.parquet"), classOf[PersonName])) { people =>
      for person <- people.asScala do
        names += person.name
    }
    // end::read[]
    assertEquals(List("Ada", "Grace"), names.toList)
