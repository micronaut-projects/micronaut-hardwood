package io.micronaut.hardwood.docs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EmployeeSchemaTest {

    @Test
    void namesColumnsAsMicronautSerializationDoes() {
        assertEquals("""
            message employee {
              required int64 id;
              required byte_array full_name (STRING);
            }
            """.strip(), EmployeeParquetSchema.SCHEMA.toString().strip());
    }
}
