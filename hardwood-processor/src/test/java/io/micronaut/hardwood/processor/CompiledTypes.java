/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.hardwood.processor;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.naming.SnakeCaseStrategy;

/**
 * Types that are on the class path when a schema that refers to them is compiled.
 */
public final class CompiledTypes {

    private CompiledTypes() {
    }

    @Serdeable(naming = SnakeCaseStrategy.class)
    @JsonIncludeProperties("city")
    public record IncludedExplicitName(@JsonProperty("city") String homeCity, @JsonProperty("count") int total) {
    }

    @Serdeable(naming = SnakeCaseStrategy.class)
    @JsonIgnoreProperties("count")
    public record IgnoredExplicitName(@JsonProperty("city") String homeCity, @JsonProperty("count") int total) {
    }

    @Serdeable(naming = SnakeCaseStrategy.class)
    @JsonIncludeProperties("homeCity")
    public record IncludedJavaName(String homeCity, int total) {
    }
}
