package io.micronaut.hardwood.docs

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class PersonName(name: String)
