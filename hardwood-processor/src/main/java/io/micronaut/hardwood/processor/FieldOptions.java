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

import dev.hardwood.metadata.LogicalType;
import dev.hardwood.writer.ColumnEncoding;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.hardwood.annotation.ParquetField;
import io.micronaut.hardwood.annotation.ParquetLogicalType;
import org.jspecify.annotations.Nullable;

/**
 * The members of {@link ParquetField} that are set, with null for those that are not.
 *
 * @param fieldId     The field id
 * @param precision   The decimal precision
 * @param scale       The decimal scale
 * @param unit        The time unit
 * @param dimensions  The number of elements of a vector
 * @param logicalType The type that the property asks for
 * @param crs         The coordinate reference system of a shape
 * @param storage     How the column is stored
 */
@Internal
record FieldOptions(@Nullable Integer fieldId,
                    @Nullable Integer precision,
                    @Nullable Integer scale,
                    LogicalType.@Nullable TimeUnit unit,
                    @Nullable Integer dimensions,
                    @Nullable ParquetLogicalType logicalType,
                    @Nullable String crs,
                    Storage storage) {

    static final FieldOptions NONE = new FieldOptions(null, null, null, null, null, null, null, Storage.DEFAULT);

    /**
     * The options in the metadata of a property or type.
     *
     * @param metadata The metadata
     * @return The options, or {@link #NONE}
     */
    static FieldOptions of(AnnotationMetadata metadata) {
        AnnotationValue<ParquetField> annotation = metadata.getAnnotation(ParquetField.class);
        if (annotation == null) {
            return NONE;
        }
        return new FieldOptions(
            integer(annotation, "fieldId"),
            integer(annotation, "precision"),
            integer(annotation, "scale"),
            annotation.contains("unit") ? annotation.enumValue("unit", LogicalType.TimeUnit.class).orElse(null) : null,
            integer(annotation, "dimensions"),
            annotation.enumValue("logicalType", ParquetLogicalType.class).filter(type -> type != ParquetLogicalType.DEFAULT).orElse(null),
            annotation.stringValue("crs").filter(crs -> !crs.isEmpty()).orElse(null),
            new Storage(
                annotation.contains("encoding") ? annotation.enumValue("encoding", ColumnEncoding.class).orElse(null) : null,
                annotation.booleanValue("bloomFilter").orElse(null)
            )
        );
    }

    /**
     * These options, with those that are not set taken from others.
     *
     * @param other The other options
     * @return The options that apply
     */
    FieldOptions or(FieldOptions other) {
        return new FieldOptions(
            fieldId != null ? fieldId : other.fieldId,
            precision != null ? precision : other.precision,
            scale != null ? scale : other.scale,
            unit != null ? unit : other.unit,
            dimensions != null ? dimensions : other.dimensions,
            logicalType != null ? logicalType : other.logicalType,
            crs != null ? crs : other.crs,
            storage.or(other.storage)
        );
    }

    /**
     * The options that the component of an array takes over. In Java {@code @ParquetField(...) BigDecimal[]}
     * annotates both the property and the component, so the options are divided between the two by what they mean.
     *
     * @return The options of the component
     */
    FieldOptions ofComponent() {
        return new FieldOptions(null, precision, scale, unit, null, logicalType, crs, storage);
    }

    private static @Nullable Integer integer(AnnotationValue<ParquetField> annotation, String member) {
        return annotation.contains(member) ? annotation.intValue(member).stream().boxed().findFirst().orElse(null) : null;
    }
}
