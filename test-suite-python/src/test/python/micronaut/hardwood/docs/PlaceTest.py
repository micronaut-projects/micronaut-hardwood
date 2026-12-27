import struct
from contextlib import closing
from typing import Annotated

import java
from dev.hardwood.row import PqFile
from jakarta.inject import Inject
from java.nio.file import Path
from micronaut.hardwood.docs.Place import Place
from micronaut.hardwood.serde import ParquetMapper
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test
from org.junit.jupiter.api.io import TempDir

PlaceParquetSchema = java.type("micronaut.hardwood.docs.PlaceParquetSchema")


@MicronautTest(startApplication=False)
class PlaceTest:
    parquet: Annotated[ParquetMapper, Inject]

    @Test
    def test_logical_types_are_in_the_schema(self) -> None:
        types = [line.strip() for line in str(PlaceParquetSchema.SCHEMA).splitlines()]
        assert types[2] == "required byte_array location (GEOMETRY(OGC:CRS84));"
        assert types[3] == "required byte_array details (JSON);"
        assert types[6] == "required fixed_len_byte_array element (FLOAT16);"
        assert types[9] == "required group photo (FILE) {"

    @Test
    def test_writes_and_reads_them(self, directory: Annotated[Path, TempDir]) -> None:
        path = directory.resolve("places.parquet")
        photo = PqFile.external("s3://photos/library.png")
        # A point in the binary format for shapes (WKB): the byte order, the type and the coordinates
        location = struct.pack("<BIdd", 1, 1, 4.9, 52.4)
        with closing(self.parquet.writer(path, Place)) as places:
            places.write(Place("Library", location, {"floors": 3, "open": True}, [0.5, -1.0, 2.0], photo))

        with closing(self.parquet.reader(path, Place)) as places:
            place = list(places)[0]
            # The bytes of Java are signed
            assert bytes(b & 0xFF for b in place.location) == location
            assert dict(place.details) == {"floors": 3, "open": True}
            assert list(place.embedding) == [0.5, -1.0, 2.0]
            assert place.photo.equals(photo)
