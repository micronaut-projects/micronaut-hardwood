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
package io.micronaut.hardwood.serde;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.annotation.AnnotationMetadataHierarchy;
import io.micronaut.serde.Keys;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.exceptions.SerdeException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Refuses a file without a column that a type cannot do without. Micronaut Serialization creates an
 * object from what a document has, and passes zero for a number that is missing. That is not wanted when
 * the column was renamed or belongs to another file.
 *
 * @param introspections The introspections of the types that are read
 */
@Internal
record RequiredColumns(SerdeIntrospections introspections) {

    private static final Set<String> OPTIONAL_PRIMITIVES = Set.of("java.util.OptionalInt", "java.util.OptionalLong", "java.util.OptionalDouble");

    /**
     * Check the columns that a deserializer turns out to look for.
     *
     * @param type    The type
     * @param keys    The names that its deserializer looks for
     * @param columns The columns of the file
     * @param path    The path of the group with the columns
     * @throws SerdeException if a required column is missing
     */
    void check(Argument<?> type, Keys keys, ColumnNode.Struct columns, String path) throws SerdeException {
        for (String column : columns.unread) {
            if (keys.indexOf(column) >= 0) {
                throw new SerdeException("The column [" + path(path, column) + "] was not read from the file, because the properties of ["
                    + type.getType().getName() + "] do not show that it is needed");
            }
        }
        check(type, List.of(ColumnNode.Struct.names(keys)), keys.caseInsensitive(), columns, path);
    }

    /**
     * Check the columns for the constructor of a type. A property that is set in another way keeps the
     * value that the constructor gave it, so it can be missing.
     *
     * @param type       The type
     * @param names      The names that its deserializer looks for
     * @param ignoreCase Whether the case of the names matters
     * @param columns    The columns of the file
     * @param path       The path of the group with the columns
     * @throws SerdeException if a required column is missing
     */
    void check(Argument<?> type, Collection<String> names, boolean ignoreCase, ColumnNode.Struct columns, String path) throws SerdeException {
        Set<String> missing = names.stream().filter(name -> !columns.has(name, ignoreCase)).collect(Collectors.toSet());
        if (missing.isEmpty()) {
            return;
        }
        BeanIntrospection<?> introspection;
        try {
            introspection = introspections.getDeserializableIntrospection(type);
        } catch (IntrospectionException e) {
            // Its deserializer decides
            return;
        }
        for (Argument<?> argument : introspection.getConstructorArguments()) {
            // A record has the annotations on the property
            AnnotationMetadata metadata = introspection.getProperty(argument.getName())
                .<AnnotationMetadata>map(property -> new AnnotationMetadataHierarchy(property.getAnnotationMetadata(), argument.getAnnotationMetadata()))
                .orElseGet(argument::getAnnotationMetadata);
            String name = PropertyNames.name(introspection, argument.getName(), metadata);
            if (missing.contains(name) && isRequired(argument) && !PropertyNames.isIgnored(metadata)
                && Arrays.stream(metadata.stringValues(SerdeConfig.class, SerdeConfig.ALIASES)).noneMatch(alias -> columns.has(alias, ignoreCase))) {
                throw new SerdeException("The file has no column [" + path(path, name) + "], which [" + type.getType().getName()
                    + "] requires. Make the property nullable or give it a default value to read files without the column");
            }
        }
    }

    static String path(String parent, String name) {
        return parent.isEmpty() || name.isEmpty() ? parent + name : parent + "." + name;
    }

    private static boolean isRequired(Argument<?> argument) {
        return !argument.isNullable() && !argument.isOptional() && !OPTIONAL_PRIMITIVES.contains(argument.getType().getName())
            && argument.getAnnotationMetadata().stringValue(Bindable.class, "defaultValue").isEmpty();
    }
}
