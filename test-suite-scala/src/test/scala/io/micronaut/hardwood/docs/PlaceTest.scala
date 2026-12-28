package io.micronaut.hardwood.docs

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertArrayEquals, assertEquals}
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.{ByteBuffer, ByteOrder}
import java.nio.file.Path
import scala.util.Using

@MicronautTest(startApplication = false)
class PlaceTest:

  @Inject
  var parquet: ParquetMapper = scala.compiletime.uninitialized

  @Test
  def logicalTypesAreInTheSchema(): Unit =
    val types = PlaceParquetSchema.SCHEMA.toString.linesIterator.map(_.trim).toList
    assertEquals("required byte_array location (GEOMETRY(OGC:CRS84));", types(2))
    assertEquals("required byte_array details (JSON);", types(3))
    assertEquals("required fixed_len_byte_array element (FLOAT16);", types(6))
    assertEquals("required group photo (FILE) {", types(9))

  @Test
  def writesAndReadsThem(@TempDir directory: Path): Unit =
    val path = directory.resolve("places.parquet")
    val place = Place(
      "Library", point(4.9, 52.4), Map("floors" -> 3, "open" -> true),
      Array(0.5f, -1f, 2f), PqFile.external("s3://photos/library.png")
    )
    Using.resource(parquet.writer(path, classOf[Place]))(_.write(place))

    val read = Using.resource(parquet.reader(path, classOf[Place]))(_.iterator().next())
    assertArrayEquals(place.location, read.location)
    assertEquals(place.details, read.details)
    assertArrayEquals(place.embedding, read.embedding)
    assertEquals(place.photo, read.photo)

  // A point in the binary format for shapes (WKB): the byte order, the type and the coordinates
  private def point(longitude: Double, latitude: Double): Array[Byte] =
    ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put(1.toByte).putInt(1).putDouble(longitude).putDouble(latitude).array()
