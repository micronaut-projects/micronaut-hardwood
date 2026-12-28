package io.micronaut.hardwood.graal;

import dev.hardwood.row.PqFile;
import dev.hardwood.writer.ColumnEncoding;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetLogicalType;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Has columns of most kinds, with nothing registered for reflection by hand.
 */
@Serdeable
@ParquetSchema
public record Order(@ParquetField(encoding = ColumnEncoding.DELTA_BINARY_PACKED) long id,
                    @ParquetField(bloomFilter = true) UUID reference,
                    Status status,
                    @ParquetField(precision = 10, scale = 2) BigDecimal total,
                    @ParquetField(precision = 20) BigInteger quantity,
                    Duration processingTime,
                    LocalDate day,
                    LocalTime time,
                    LocalDateTime delivery,
                    Instant placed,
                    OffsetDateTime billedAt,
                    boolean gift,
                    @Nullable Address address,
                    List<Line> lines,
                    Map<String, Integer> stock,
                    Map<Integer, String> notes,
                    @ParquetField(dimensions = 3) List<Float> embedding,
                    Optional<String> coupon,
                    OptionalInt priority,
                    @Nullable Double rating,
                    @ParquetField(logicalType = ParquetLogicalType.FLOAT16) float weight,
                    @ParquetField(logicalType = ParquetLogicalType.JSON) Map<String, Object> attributes,
                    @ParquetField(logicalType = ParquetLogicalType.JSON) Address billing,
                    JsonNode source,
                    @Nullable PqFile receipt) {

    public enum Status {
        OPEN, PAID
    }

    @Serdeable
    public record Address(String street, @Nullable String city) {
    }

    @Serdeable
    public record Line(String product, int quantity) {
    }
}
