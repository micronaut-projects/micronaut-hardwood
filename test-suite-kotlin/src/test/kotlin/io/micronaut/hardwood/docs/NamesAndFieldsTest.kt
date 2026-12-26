package io.micronaut.hardwood.docs

import dev.hardwood.writer.WriterConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NamesAndFieldsTest {

    @Test
    fun namesColumnsAsMicronautSerializationDoes() {
        assertEquals("""
            message employee {
              required int64 id;
              required byte_array full_name (STRING);
            }
            """.trimIndent().trim(), EmployeeParquetSchema.SCHEMA.toString().trim())
    }

    @Test
    fun fieldOptionsAreInTheSchema() {
        assertEquals("""
            message invoice {
              required int64 id = 1;
              required int64 total (DECIMAL(12, 2)) = 2;
              required group payments (LIST) {
                repeated group list {
                  required int64 element (DECIMAL(12, 2));
                }
              }
              required int64 issued (TIMESTAMP(MILLIS, UTC));
              required group embedding (FINITE_VECTOR(3)) {
                repeated group list {
                  required float element;
                }
              }
            }
            """.trimIndent().trim(), InvoiceParquetSchema.SCHEMA.toString().trim())
    }

    @Test
    fun theBloomFilterIsInTheConfigurationOfTheWriter() {
        assertEquals(setOf("id"), InvoiceParquetSchema().configure(WriterConfig.builder()).build().bloomFilters().keys)
    }
}
