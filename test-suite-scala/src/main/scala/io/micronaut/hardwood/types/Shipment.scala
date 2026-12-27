package io.micronaut.hardwood.types

import io.micronaut.hardwood.annotation.{ParquetField, ParquetSchema}
import io.micronaut.serde.annotation.Serdeable

enum Priority:
  case Low, High

enum Carrier extends java.lang.Enum[Carrier]:
  case Rail, Road

@Serdeable
case class Parcel(weight: Double, labels: Set[String])

/** Has some of the columns of [[Shipment]], and others that it does not have. */
@Serdeable
case class ShipmentSummary(id: Long, weight: Option[Double], comment: Option[String] = None, unit: String = "kg")

/** Requires a column that [[Shipment]] does not have. */
@Serdeable
case class ShipmentWithComment(id: Long, comment: Option[String])

/** Has a property of each type that only Scala has. */
@Serdeable
@ParquetSchema
case class Shipment(
  id: Long,
  priority: Priority,
  carrier: Option[Carrier],
  weight: Option[Double],
  quantity: Option[Int],
  parcels: Vector[Parcel],
  stops: Seq[Option[String]],
  counts: Map[String, Long],
  history: List[Priority],
  byPriority: Map[Priority, Int],
  byCarrier: Map[Carrier, Int],
  notes: Option[Map[String, List[String]]],
  @ParquetField(precision = 12, scale = 2) price: Option[java.math.BigDecimal]
)
