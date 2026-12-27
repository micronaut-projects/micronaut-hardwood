import java
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test

EmployeeParquetSchema = java.type("micronaut.hardwood.docs.EmployeeParquetSchema")


@MicronautTest(startApplication=False)
class EmployeeSchemaTest:
    @Test
    def test_names_columns_as_micronaut_serialization_does(self) -> None:
        assert str(EmployeeParquetSchema.SCHEMA).strip() == """\
message employee {
  required int64 id;
  required byte_array full_name (STRING);
}"""
