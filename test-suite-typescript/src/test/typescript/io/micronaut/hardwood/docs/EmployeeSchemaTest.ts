import { EmployeeParquetSchema } from "java:io.micronaut.hardwood.docs";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";

@MicronautTest({ startApplication: false })
export class EmployeeSchemaTest {

    @Test
    namesColumnsAsMicronautSerializationDoes(): void {
        Assertions.assertEquals(`\
message employee {
  required int64 id;
  required byte_array full_name (STRING);
}`, EmployeeParquetSchema.SCHEMA.toString().trim());
        Assertions.assertEquals("full_name", EmployeeParquetSchema.FULL_NAME);
    }
}
