package io.micronaut.hardwood.docs

import dev.hardwood.row.PqFile
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path

@MicronautTest(startApplication = false)
class PlaceTest extends Specification {

    @Inject
    ParquetMapper parquet

    @TempDir
    Path directory

    void "logical types are in the schema"() {
        when:
        List<String> types = PlaceParquetSchema.SCHEMA.toString().readLines()*.trim()

        then:
        types[2] == 'required byte_array location (GEOMETRY(OGC:CRS84));'
        types[3] == 'required byte_array details (JSON);'
        types[6] == 'required fixed_len_byte_array element (FLOAT16);'
        types[9] == 'required group photo (FILE) {'
    }

    void "writes and reads them"() {
        given:
        Path path = directory.resolve('places.parquet')
        Place place = new Place('Library', [1, 1, 0, 0, 0] as byte[], [floors: 3, tags: ['books', 'quiet']],
            [0.5f, -1f, 2f] as float[], PqFile.external('s3://photos/library.png'))

        when:
        parquet.writer(path, Place).withCloseable { it.write(place) }
        Place read = parquet.reader(path, Place).withCloseable { it.toList().first() }

        then:
        read.location() == place.location()
        read.details() == place.details()
        read.embedding() == place.embedding()
        read.photo() == place.photo()
    }
}
