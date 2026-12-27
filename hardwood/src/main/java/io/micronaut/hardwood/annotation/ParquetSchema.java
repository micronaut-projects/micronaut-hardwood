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
package io.micronaut.hardwood.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates the Parquet schema of a record or bean at compile time.
 *
 * <p>For a type {@code Person} the {@code micronaut-hardwood-processor} module generates a
 * {@code PersonParquetSchema} class in the same package. It is a bean implementing
 * {@link io.micronaut.hardwood.ParquetSchemaDefinition}, and its {@code SCHEMA} constant is available
 * without a bean context. The class also has a constant with the name of each column, called after the
 * property: that of {@code fullName} is {@code FULL_NAME}.</p>
 *
 * <p>Every property that Micronaut Serialization writes becomes a column, named as Micronaut
 * Serialization names it. Primitive properties and references are {@code REQUIRED}. Properties that are
 * {@code Nullable} or {@link java.util.Optional} are {@code OPTIONAL}, and so are those that Micronaut
 * Serialization can leave out, because of a {@code @JsonView} or a {@code @JsonInclude} rule such as
 * {@code NON_DEFAULT}.</p>
 *
 * @since 1.0.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ParquetSchema {

    /**
     * The schema (message) name.
     *
     * @return The name, or an empty string to use the simple name of the type with a lower case first letter
     */
    String value() default "";
}
