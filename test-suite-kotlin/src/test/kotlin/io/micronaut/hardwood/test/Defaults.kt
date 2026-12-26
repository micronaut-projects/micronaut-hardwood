package io.micronaut.hardwood.test

import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable

/**
 * Writes files without the other columns that the types below have.
 */
@Serdeable
@ParquetSchema
data class OnlyId(val id: Long)

@Serdeable
data class Defaults(
    val id: Long,
    val rating: Int = 3,
    val comment: String = "none",
    val tags: List<String> = listOf("new")
)

@Serdeable
data class NoDefaults(val id: Long, val rating: Int)

@Serdeable
class MutableDefaults {
    var id: Long = 0
    var rating: Int = 3
    var nullableRating: Int? = 3
    var comment: String = "none"
}
