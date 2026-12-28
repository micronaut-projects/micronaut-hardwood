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

/**
 * The Parquet types that a column can only have if a property asks for them, because its Java type has a
 * column of another type.
 *
 * @since 1.0.0
 */
public enum ParquetLogicalType {

    /**
     * The type that follows from the Java type.
     */
    DEFAULT,

    /**
     * A JSON document. Text is stored as it is, so it has to be valid JSON. A map or an object with properties
     * is written as JSON, which stores a value of any shape or depth in one column.
     */
    JSON,

    /**
     * A BSON document, for a {@code byte[]}.
     */
    BSON,

    /**
     * A shape on a plane as Well-Known Binary (WKB), for a {@code byte[]}.
     */
    GEOMETRY,

    /**
     * A shape on a sphere as Well-Known Binary (WKB), for a {@code byte[]}. Its edges are the shortest lines on
     * the sphere.
     */
    GEOGRAPHY,

    /**
     * A floating point number with half precision, for a {@code float}. It takes half of the space and has
     * about three digits, up to 65504. A value is rounded to the nearest one.
     */
    FLOAT16
}
