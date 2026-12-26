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
import dev.hardwood.metadata.PhysicalType;
import io.micronaut.core.annotation.Internal;

import java.util.List;

/**
 * The Parquet type of a column, independent of the source language it is generated for.
 */
@Internal
sealed interface ColumnType {

    /**
     * A leaf without an annotation.
     *
     * @param type The physical type
     */
    record Physical(PhysicalType type) implements ColumnType {
    }

    /**
     * A leaf whose physical type follows from its annotation.
     *
     * @param type The annotation
     */
    record Logical(LogicalType type) implements ColumnType {
    }

    /**
     * A nested record or bean.
     *
     * @param columns The fields
     */
    record Struct(List<Column> columns) implements ColumnType {
    }

    /**
     * A collection or array.
     *
     * @param element The element
     */
    record ListOf(Slot element) implements ColumnType {
    }

    /**
     * A map.
     *
     * @param key   The key type, which is always required
     * @param value The value
     */
    record MapOf(ColumnType key, Slot value) implements ColumnType {
    }

    /**
     * A named field of the schema or of a struct.
     *
     * @param name The column name
     * @param slot The value the column holds
     */
    record Column(String name, Slot slot) {
    }

    /**
     * A place that holds a value: a column, a list element or a map value.
     *
     * @param type     The type of the value
     * @param optional Whether the value can be null
     */
    record Slot(ColumnType type, boolean optional) {
    }
}
