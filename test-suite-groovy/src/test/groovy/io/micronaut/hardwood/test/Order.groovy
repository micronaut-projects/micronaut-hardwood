package io.micronaut.hardwood.test

import groovy.transform.EqualsAndHashCode
import groovy.transform.ToString
import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable
import org.jspecify.annotations.Nullable

import java.time.Instant

/**
 * A mutable class, with the kinds of columns that need more than one value.
 */
@Serdeable
@ParquetSchema
@EqualsAndHashCode
@ToString
class Order {
    long id
    Status status
    @ParquetField(precision = 10, scale = 2)
    BigDecimal total
    Instant placed
    @Nullable
    Address address
    List<Line> lines
    Map<String, Integer> stock
    @Nullable
    Integer rating

    enum Status { OPEN, PAID }

    @Serdeable
    @EqualsAndHashCode
    @ToString
    static class Address {
        String street
        @Nullable
        String city
    }

    @Serdeable
    @EqualsAndHashCode
    @ToString
    static class Line {
        String product
        int quantity
    }
}
