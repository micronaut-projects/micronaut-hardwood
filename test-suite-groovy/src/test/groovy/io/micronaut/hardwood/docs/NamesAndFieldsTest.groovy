package io.micronaut.hardwood.docs

import spock.lang.Specification

class NamesAndFieldsTest extends Specification {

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
}
