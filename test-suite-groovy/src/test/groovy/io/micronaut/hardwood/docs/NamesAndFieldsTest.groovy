package io.micronaut.hardwood.docs

import dev.hardwood.writer.WriterConfig
import io.micronaut.hardwood.ParquetSchemaDefinition
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

@MicronautTest(startApplication = false)
class NamesAndFieldsTest extends Specification {

    // Groovy does not know the generated class yet when it resolves the types in this one
    @Inject
    ParquetSchemaDefinition<Invoice> invoiceSchema

    void "names columns as Micronaut Serialization does"() {
        expect:
        EmployeeParquetSchema.SCHEMA.toString().strip() == '''
            message employee {
              required int64 id;
              required byte_array full_name (STRING);
            }
            '''.stripIndent().strip()
    }

    void "field options are in the schema"() {
        expect:
        InvoiceParquetSchema.SCHEMA.toString().strip() == '''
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
            '''.stripIndent().strip()
    }

    void "the Bloom filter is in the configuration of the writer"() {
        expect:
        invoiceSchema.configure(WriterConfig.builder()).build().bloomFilters().keySet() == ['id'] as Set
    }
}
