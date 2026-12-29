import java
from dev.hardwood.writer import WriterConfig
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test

InvoiceParquetSchema = java.type("micronaut.hardwood.docs.InvoiceParquetSchema")


@MicronautTest(startApplication=False)
class InvoiceSchemaTest:
    @Test
    def test_field_options_are_in_the_schema(self) -> None:
        assert str(InvoiceParquetSchema.SCHEMA).strip() == """\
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
      required double element;
    }
  }
}"""

    @Test
    def test_the_bloom_filter_is_in_the_configuration_of_the_writer(self) -> None:
        config = InvoiceParquetSchema().configure(WriterConfig.builder()).build()
        assert list(config.bloomFilters().keySet()) == ["id"]
