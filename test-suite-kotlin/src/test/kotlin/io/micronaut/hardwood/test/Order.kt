package io.micronaut.hardwood.test

import io.micronaut.hardwood.annotation.ParquetField
import io.micronaut.hardwood.annotation.ParquetSchema
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal
import java.time.Instant

/**
 * A data class with the kinds of columns that need more than one value.
 */
@Serdeable
@ParquetSchema
data class Order(
    val id: Long,
    val status: Status,
    @ParquetField(precision = 10, scale = 2) val total: BigDecimal,
    val placed: Instant,
    val address: Address?,
    val lines: List<Line>,
    val stock: Map<String, Int>,
    val rating: Int? = null
) {
    enum class Status { OPEN, PAID }

    @Serdeable
    data class Address(val street: String, val city: String?)

    @Serdeable
    data class Line(val product: String, val quantity: Int)
}
