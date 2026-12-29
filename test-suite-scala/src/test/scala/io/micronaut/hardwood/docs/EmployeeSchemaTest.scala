package io.micronaut.hardwood.docs

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EmployeeSchemaTest:

  @Test
  def namesColumnsAsMicronautSerializationDoes(): Unit =
    assertEquals(
      """message employee {
        |  required int64 id;
        |  required byte_array full_name (STRING);
        |}""".stripMargin,
      EmployeeParquetSchema.SCHEMA.toString.strip()
    )
