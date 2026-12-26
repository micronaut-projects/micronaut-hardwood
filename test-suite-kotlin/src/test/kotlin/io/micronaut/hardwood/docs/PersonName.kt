package io.micronaut.hardwood.docs

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class PersonName(val name: String)
