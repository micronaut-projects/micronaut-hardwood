package io.micronaut.hardwood.test

import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable

@Serdeable
class Defaults {
    long id
    int rating = 3
    String comment = 'none'

    /**
     * Writes files without the other columns.
     */
    @Serdeable
    @ParquetSchema
    static class OnlyId {
        long id
    }
}
