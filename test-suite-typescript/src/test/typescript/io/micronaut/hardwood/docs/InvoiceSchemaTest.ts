import { WriterConfig } from "java:dev.hardwood.writer";
import { InvoiceParquetSchema } from "java:io.micronaut.hardwood.docs";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";

@MicronautTest({ startApplication: false })
export class InvoiceSchemaTest {

    @Test
    fieldOptionsAreInTheSchema(): void {
        Assertions.assertEquals(`\
message invoice {
  required int64 id = 1;
  required int64 total (DECIMAL(12, 2)) = 2;
  required int64 issued (TIMESTAMP(MILLIS, UTC));
  required group embedding (FINITE_VECTOR(3)) {
    repeated group list {
      required double element;
    }
  }
}`, InvoiceParquetSchema.SCHEMA.toString().trim());
    }

    @Test
    theBloomFilterIsInTheConfigurationOfTheWriter(): void {
        const config = new InvoiceParquetSchema().configure(WriterConfig.builder()).build();
        Assertions.assertEquals("id", Array.from(config.bloomFilters().keySet()).join());
    }
}
