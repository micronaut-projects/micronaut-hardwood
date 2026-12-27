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

import dev.hardwood.metadata.LogicalType;
import dev.hardwood.writer.ColumnEncoding;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Describes what the Java type of a property cannot say about its Parquet column.
 *
 * <p>On a type argument it describes the elements of a list, or the keys or values of a map:
 * {@code List<@ParquetField(precision = 10, scale = 2) BigDecimal>}.</p>
 *
 * @since 1.0.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.TYPE_USE})
public @interface ParquetField {

    /**
     * The id of the column, which table formats such as Apache Iceberg use to find a column after it is renamed.
     *
     * @return The id, zero or greater. The default is no id
     */
    int fieldId() default -1;

    /**
     * The total number of digits of a {@link java.math.BigDecimal} or {@link java.math.BigInteger}, which
     * these types require.
     *
     * @return The precision
     */
    int precision() default 0;

    /**
     * The number of digits of a {@link java.math.BigDecimal} after the decimal point.
     *
     * @return The scale
     */
    int scale() default 0;

    /**
     * The unit in which a time or timestamp is stored. A value with a finer resolution is truncated.
     *
     * @return The unit
     */
    LogicalType.TimeUnit unit() default LogicalType.TimeUnit.MICROS;

    /**
     * The number of elements of an array or collection that always has the same length, such as an
     * embedding. The column is then a vector instead of a list. Every element has to be present, and
     * floating point elements have to be finite.
     *
     * @return The number of elements. The default is a list of any length
     */
    int dimensions() default 0;

    /**
     * The type of the column, if it is not the one that follows from the Java type.
     *
     * @return The type
     */
    ParquetLogicalType logicalType() default ParquetLogicalType.DEFAULT;

    /**
     * The coordinate reference system of a {@link ParquetLogicalType#GEOMETRY} or
     * {@link ParquetLogicalType#GEOGRAPHY}, such as {@code EPSG:3857}.
     *
     * @return The coordinate reference system. The default is longitude and latitude, {@code OGC:CRS84}
     */
    String crs() default "";

    /**
     * How the values are encoded, for a column whose values have a structure that the default does not make
     * use of. It takes effect for a writer that is configured with
     * {@link io.micronaut.hardwood.ParquetSchemaDefinition#configure}.
     *
     * @return The encoding. The default lets the writer choose one that all readers know
     */
    ColumnEncoding encoding() default ColumnEncoding.AUTO;

    /**
     * Whether to store a Bloom filter, with which a reader that looks for a value can skip the parts of a
     * file that do not have it. This helps for values that are different in most records, such as an id. It
     * takes effect like {@link #encoding()}.
     *
     * @return True for a Bloom filter
     */
    boolean bloomFilter() default false;
}
