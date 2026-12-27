package io.micronaut.hardwood.types

import dev.hardwood.{InputFile, OutputFile}
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows, assertTrue}
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.math.BigDecimal
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Using

@MicronautTest(startApplication = false)
class ShipmentTest:

  @Inject
  var parquet: ParquetMapper = scala.compiletime.uninitialized

  @Test
  def writesAndReadsTheTypesOfScala(@TempDir directory: Path): Unit =
    val path = directory.resolve("shipments.parquet")
    val shipments = List(
      Shipment(
        1, Priority.High, Some(Carrier.Rail), Some(2.5), Some(3),
        Vector(Parcel(1.5, Set("fragile", "blue")), Parcel(1, Set.empty)),
        Seq(Some("Oslo"), None), Map("boxes" -> 2L), List(Priority.Low, Priority.High),
        Map(Priority.Low -> 1), Map(Carrier.Road -> 2), Some(Map("en" -> List("a", "b"))), Some(BigDecimal("10.25"))
      ),
      Shipment(2, Priority.Low, None, None, None, Vector.empty, Seq.empty, Map.empty, List.empty, Map.empty, Map.empty, None, None)
    )
    Using.resource(parquet.writer(OutputFile.of(path), classOf[Shipment]))(_.writeAll(shipments.asJava))
    Using.resource(parquet.reader(InputFile.of(path), classOf[Shipment])) { reader =>
      assertEquals(shipments, reader.asScala.toList)
    }

  @Test
  def aMissingColumnNeedsADefaultValue(@TempDir directory: Path): Unit =
    val path = directory.resolve("shipments.parquet")
    val shipment = Shipment(
      1, Priority.High, None, Some(2.5), None, Vector.empty, Seq.empty, Map.empty, List.empty, Map.empty, Map.empty, None, None
    )
    Using.resource(parquet.writer(OutputFile.of(path), classOf[Shipment]))(_.write(shipment))

    Using.resource(parquet.reader(InputFile.of(path), classOf[ShipmentSummary])) { reader =>
      assertEquals(List(ShipmentSummary(1, Some(2.5), None, "kg")), reader.asScala.toList)
    }
    // Micronaut Serialization would read the option as null
    val failure = assertThrows(
      classOf[SerdeException],
      () => parquet.reader(InputFile.of(path), classOf[ShipmentWithComment]).close()
    )
    assertTrue(failure.getMessage.startsWith("The file has no column [comment]"), failure.getMessage)
