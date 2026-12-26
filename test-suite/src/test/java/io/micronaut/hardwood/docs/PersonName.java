package io.micronaut.hardwood.docs;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public record PersonName(String name) {
}
