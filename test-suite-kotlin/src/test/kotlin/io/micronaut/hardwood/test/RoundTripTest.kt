package io.micronaut.hardwood.test

import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant

@MicronautTest(startApplication = false)
class RoundTripTest {

    @Inject
    lateinit var parquet: ParquetMapper

    @TempDir
    lateinit var directory: Path

    @Test
    fun aDataClassWithNestedTypesIsReadAsItWasWritten() {
        val orders = listOf(
            Order(
                1,
                Order.Status.PAID,
                BigDecimal("12.50"),
                Instant.parse("2026-01-05T10:15:30Z"),
                Order.Address("Main Street", "London"),
                listOf(Order.Line("tea", 2), Order.Line("milk", 1)),
                mapOf("tea" to 10, "milk" to 0),
                5
            ),
            Order(2, Order.Status.OPEN, BigDecimal("0.00"), Instant.EPOCH, null, listOf(), mapOf())
        )

        assertEquals(orders, read(write(orders, Order::class.java), Order::class.java))
    }

    @Test
    fun aMissingColumnHasTheDefaultOfTheConstructor() {
        assertEquals(listOf(Defaults(1, 3, "none", listOf("new"))), read(write(listOf(OnlyId(1)), OnlyId::class.java), Defaults::class.java))
    }

    @Test
    fun aMissingColumnWithoutADefaultIsRefused() {
        val path = write(listOf(OnlyId(1)), OnlyId::class.java)

        val e = assertThrows(SerdeException::class.java) { read(path, NoDefaults::class.java) }
        assertTrue(e.message!!.startsWith("The file has no column [rating], which [${NoDefaults::class.java.name}] requires"), e.message)
    }

    @Test
    fun aMissingNumberOfAMutableClassIsZeroUnlessItIsNullable() {
        val record = read(write(listOf(OnlyId(1)), OnlyId::class.java), MutableDefaults::class.java).single()

        assertEquals(1, record.id)
        // Micronaut Serialization does the same with JSON
        assertEquals(0, record.rating)
        assertEquals(3, record.nullableRating)
        assertEquals("none", record.comment)
    }

    private fun <T : Any> write(records: List<T>, type: Class<T>): Path {
        val path = directory.resolve("records.parquet")
        parquet.writer(OutputFile.of(path), type).use { it.writeAll(records) }
        return path
    }

    private fun <T : Any> read(path: Path, type: Class<T>): List<T> =
        parquet.reader(InputFile.of(path), type).use { it.stream().toList() }
}
