package io.micronaut.hardwood.test

import dev.hardwood.InputFile
import dev.hardwood.OutputFile
import io.micronaut.hardwood.serde.ParquetMapper
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path
import java.time.Instant

@MicronautTest(startApplication = false)
class RoundTripTest extends Specification {

    @Inject
    ParquetMapper parquet

    @TempDir
    Path directory

    void "a mutable class with nested types is read as it was written"() {
        given:
        Path path = directory.resolve('orders.parquet')
        List<Order> orders = [
            new Order(
                id: 1,
                status: Order.Status.PAID,
                total: 12.50,
                placed: Instant.parse('2026-01-05T10:15:30Z'),
                address: new Order.Address(street: 'Main Street', city: 'London'),
                lines: [new Order.Line(product: 'tea', quantity: 2), new Order.Line(product: 'milk', quantity: 1)],
                stock: [tea: 10, milk: 0],
                rating: 5
            ),
            new Order(id: 2, status: Order.Status.OPEN, total: 0.00, placed: Instant.EPOCH, lines: [], stock: [:])
        ]

        when:
        try (def writer = parquet.writer(OutputFile.of(path), Order)) {
            writer.writeAll(orders)
        }

        then:
        try (def reader = parquet.reader(InputFile.of(path), Order)) {
            assert reader.stream().toList() == orders
        }
    }

    void "a missing column leaves the default of the property"() {
        given:
        Path path = directory.resolve('ids.parquet')

        when:
        try (def writer = parquet.writer(OutputFile.of(path), Defaults.OnlyId)) {
            writer.write(new Defaults.OnlyId(id: 1))
        }

        then:
        try (def reader = parquet.reader(InputFile.of(path), Defaults)) {
            def record = reader.stream().toList().first()
            assert record.id == 1
            assert record.rating == 3
            assert record.comment == 'none'
        }
    }
}
