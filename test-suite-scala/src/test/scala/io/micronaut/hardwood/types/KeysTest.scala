package io.micronaut.hardwood.types

import dev.hardwood.{InputFile, OutputFile}
import dev.hardwood.metadata.{LogicalType, PhysicalType, RepetitionType}
import dev.hardwood.schema.FileSchema
import dev.hardwood.writer.ParquetFileWriter
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows, assertTrue}
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.io.UncheckedIOException
import java.nio.file.Path
import java.util.UUID
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Checks that no entry of a map of Scala is lost when its keys are converted from text. */
@MicronautTest(startApplication = false)
class KeysTest:

  @TempDir
  var directory: Path = scala.compiletime.uninitialized

  @Inject
  var parquet: ParquetMapper = scala.compiletime.uninitialized

  @Test
  def readsTheKeysOfADocument(): Unit =
    write(DocumentText("""{"1":"a","2":"b"}"""))
    assertEquals(NumberKeys(Map(1 -> "a", 2 -> "b")), read(classOf[NumberKeys]))

  @Test
  def keysOfADocumentThatAreTheSameAreRefused(): Unit =
    write(DocumentText("""{"1":"a","01":"b"}"""))
    assertRefused(classOf[NumberKeys], "The keys [1] and [01] in the column [value] are the same Integer")

  @Test
  def zeroHasNoSignAsAKey(): Unit =
    write(DocumentText("""{"-0.0":"a","1.0":"b"}"""))
    assertEquals(RealKeys(Map(-0.0 -> "a", 1.0 -> "b")), read(classOf[RealKeys]))

    write(DocumentText("""{"-0.0":"a","0.0":"b"}"""))
    assertRefused(classOf[RealKeys], "The keys [-0.0] and [0.0] in the column [value] are the same Double")

  @Test
  def zeroHasNoSignAsAKeyOfAMap(): Unit =
    writeMap(PhysicalType.DOUBLE, -0.0 -> "a", 1.0 -> "b")
    assertEquals(RealKeys(Map(-0.0 -> "a", 1.0 -> "b")), read(classOf[RealKeys]))
    writeMap(PhysicalType.DOUBLE, -0.0 -> "a", 0.0 -> "b")
    assertRefused(classOf[RealKeys], "The keys [-0.0] and [0.0] in the column [value] are the same Double")

    writeMap(PhysicalType.FLOAT, -0.0 -> "a", 1.0 -> "b")
    assertEquals(FloatKeys(Map(-0f -> "a", 1f -> "b")), read(classOf[FloatKeys]))
    writeMap(PhysicalType.FLOAT, -0.0 -> "a", 0.0 -> "b")
    assertRefused(classOf[FloatKeys], "The keys [-0.0] and [0.0] in the column [value] are the same Float")
    assertRefused(classOf[RealKeys], "The keys [-0.0] and [0.0] in the column [value] are the same Double")

  @Test
  def keysOfAMapThatAreTheSameAreRefused(): Unit =
    val id = new UUID(1, 10).toString
    write(TextKeys(Map(id -> "a")))
    assertEquals(IdKeys(Map(new UUID(1, 10) -> "a")), read(classOf[IdKeys]))

    write(TextKeys(Map(id -> "a", id.toUpperCase -> "b")))
    assertRefused(classOf[IdKeys], "in the column [value] are the same UUID")

  @Test
  def textIsNotReadAsNumbers(): Unit =
    write(TextKeys(Map("1" -> "a")))
    assertRefused(classOf[NumberKeys], "Cannot read keys of the type Integer from the map in the column [value]")

  private def path: Path = directory.resolve("keys.parquet")

  private def write[T](record: T): Unit =
    Using.resource(parquet.writer(OutputFile.of(path), record.getClass.asInstanceOf[Class[T]]))(_.write(record))

  /** A schema for a type cannot have a map with such keys, but a file of another program can. */
  private def writeMap(keyType: PhysicalType, entries: (Double, String)*): Unit =
    val schema = FileSchema
      .builder("keys")
      .map("value", RepetitionType.REQUIRED, _.primitive(keyType), _.primitive(LogicalType.string(), RepetitionType.REQUIRED))
      .build()
    Using.resource(ParquetFileWriter.create(OutputFile.of(path), schema)) { writer =>
      writer.rowWriter().writeRow { row =>
        row.setMap("value", map =>
          entries.foreach { (key, value) =>
            val entry = if keyType == PhysicalType.FLOAT then map.addFloatKey(key.toFloat) else map.addDoubleKey(key)
            entry.setStringValue(value)
          }
        )
      }
    }

  private def read[T](recordType: Class[T]): T =
    Using.resource(parquet.reader(InputFile.of(path), recordType))(_.asScala.toList.head)

  private def assertRefused(recordType: Class[?], message: String): Unit =
    val failure = assertThrows(classOf[UncheckedIOException], () => read(recordType)).getCause
    assertTrue(failure.getMessage.contains(message), failure.getMessage)
