package io.micronaut.hardwood.docs

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path

@MicronautTest(startApplication = false)
class PlaceTest {

    @Inject
    lateinit var parquet: ParquetMapper

    @Test
    fun logicalTypesAreInTheSchema() {
        val types = PlaceParquetSchema.SCHEMA.toString().lines().map { it.trim() }
        assertEquals("required byte_array location (GEOMETRY(OGC:CRS84));", types[2])
        assertEquals("required byte_array details (JSON);", types[3])
        assertEquals("required fixed_len_byte_array element (FLOAT16);", types[6])
        assertEquals("required group photo (FILE) {", types[9])
    }

    @Test
    fun writesAndReadsThem(@TempDir directory: Path) {
        val path = directory.resolve("places.parquet")
        val place = Place(
            "Library", point(4.9, 52.4), mapOf("floors" to 3, "tags" to listOf("books", "quiet")),
            floatArrayOf(0.5f, -1f, 2f), PqFile.external("s3://photos/library.png")
        )
        parquet.writer(path, Place::class.java).use { it.write(place) }

        val read = parquet.reader(path, Place::class.java).use { it.toList().single() }
        assertArrayEquals(place.location, read.location)
        assertEquals(place.details, read.details)
        assertArrayEquals(place.embedding, read.embedding)
        assertEquals(place.photo, read.photo)
    }

    // A point in the binary format for shapes (WKB): the byte order, the type and the coordinates
    private fun point(longitude: Double, latitude: Double): ByteArray =
        ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(1).putDouble(longitude).putDouble(latitude).array()
}
