package io.micronaut.hardwood.docs

import io.micronaut.serde.annotation.Serdeable

@Serdeable
record PersonName(String name) {
}
