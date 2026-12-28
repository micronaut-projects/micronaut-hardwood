package io.micronaut.hardwood.graal;

import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;

/**
 * Reads a few columns of an {@link Order}.
 */
@Serdeable
public record OrderSummary(long id, BigDecimal total) {
}
