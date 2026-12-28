package io.micronaut.hardwood.docs;

import dev.hardwood.writer.WriterConfig;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InvoiceSchemaTest {

    @Test
    void fieldOptionsAreInTheSchema() {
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
            """.strip(), InvoiceParquetSchema.SCHEMA.toString().strip());
    }

    @Test
    void theBloomFilterIsInTheConfigurationOfTheWriter() {
        assertEquals(Set.of("id"), new InvoiceParquetSchema().configure(WriterConfig.builder()).build().bloomFilters().keySet());
    }
}
