package io.micronaut.hardwood.types

import dev.hardwood.schema.FileSchema
import io.micronaut.scala.processing.test.ScalaCompiler
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows, assertTrue}
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Compiles case classes with the types that only Scala has. */
class ScalaTypesTest:

  @Test
  def optionsAndCollectionsHaveColumns(): Unit =
    val schema = schemaOf(
      """case class Holder(
        |  number: Option[Int],
        |  names: Option[List[String]],
        |  others: Seq[Option[Other]],
        |  scores: Map[String, Vector[Long]],
        |  tags: Set[String],
        |  kind: Kind,
        |  kinds: List[Kind],
        |  @ParquetField(precision = 12, scale = 2) price: Option[java.math.BigDecimal],
        |  @ParquetField(dimensions = 3) embedding: List[Float]
        |)
        |
        |case class Other(value: Double)
        |
        |enum Kind:
        |  case Home, Work
        |  class Helper(value: Int)
        |
        |object Kind:
        |  case class Label(text: String)
        |""".stripMargin
    )

    assertEquals(
      """message holder {
        |  optional int32 number;
        |  optional group names (LIST) {
        |    repeated group list {
        |      required byte_array element (STRING);
        |    }
        |  }
        |  required group others (LIST) {
        |    repeated group list {
        |      optional group element {
        |        required double value;
        |      }
        |    }
        |  }
        |  required group scores (MAP) {
        |    repeated group key_value {
        |      required byte_array key (STRING);
        |      required group value (LIST) {
        |        repeated group list {
        |          required int64 element;
        |        }
        |      }
        |    }
        |  }
        |  required group tags (LIST) {
        |    repeated group list {
        |      required byte_array element (STRING);
        |    }
        |  }
        |  required byte_array kind (ENUM);
        |  required group kinds (LIST) {
        |    repeated group list {
        |      required byte_array element (ENUM);
        |    }
        |  }
        |  optional int64 price (DECIMAL(12, 2));
        |  required group embedding (FINITE_VECTOR(3)) {
        |    repeated group list {
        |      required float element;
        |    }
        |  }
        |}""".stripMargin,
      schema.toString.strip()
    )

  @ParameterizedTest
  @CsvSource(
    delimiter = '|',
    value = Array(
      "Shape                  | has an enum type with cases that have parameters",
      "Shape.Circle           | has an enum type with cases that have parameters",
      "Option[java.util.OptionalInt] | is an optional of an optional, and a column cannot tell which of them is empty",
      "Option[Option[Int]]    | is an optional of an optional, and a column cannot tell which of them is empty",
      "BigDecimal             | has type [scala.math.BigDecimal], which has no Parquet column type",
      "Either[String, Int]    | has type [scala.util.Either], which has no Parquet column type",
      "Map[List[Int], String] | is a map with keys of type [scala.collection.immutable.List]"
    )
  )
  def otherTypesFailTheCompilation(propertyType: String, message: String): Unit =
    val failure = assertThrows(
      classOf[IllegalStateException],
      () =>
        schemaOf(
          s"""case class Holder(value: $propertyType)
             |
             |enum Shape:
             |  case Circle(radius: Double)
             |  case Point
             |""".stripMargin
        )
    )

    assertTrue(failure.getMessage.contains(s"property [value] $message"), failure.getMessage)

  private def schemaOf(types: String): FileSchema =
    ScalaCompiler
      .buildClassLoader(
        "test.Holder",
        s"""package test
           |
           |import io.micronaut.hardwood.annotation.{ParquetField, ParquetSchema}
           |
           |@ParquetSchema
           |$types""".stripMargin
      )
      .loadClass("test.HolderParquetSchema")
      .getField("SCHEMA")
      .get(null)
      .asInstanceOf[FileSchema]
