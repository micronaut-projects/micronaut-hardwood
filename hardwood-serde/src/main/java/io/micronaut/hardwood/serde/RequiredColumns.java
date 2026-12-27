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
import io.micronaut.serde.Keys;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.exceptions.SerdeException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Refuses a file without a column that a type cannot do without. Micronaut Serialization creates an
 * object from what a document has, and passes zero for a number that is missing. That is not wanted when
 * the column was renamed or belongs to another file.
 *
 * @param registry Has the introspections and naming strategies of the types that are read
 */
@Internal
record RequiredColumns(ParquetSerdeRegistry registry) {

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
        check(type, List.of(ColumnNode.Struct.names(keys)), name -> columns.has(name, keys.caseInsensitive()), name -> noColumn(path, name));
    }

    /**
     * Check the columns of a file for the names in the metadata of its type.
     *
     * @param type    The type
     * @param names   The names that its deserializer looks for
     * @param columns The columns of the file
     * @throws SerdeException if a required column is missing
     */
    void check(Argument<?> type, Collection<String> names, ColumnNode.Struct columns) throws SerdeException {
        check(type, names, name -> columns.has(name, false), name -> noColumn("", name));
    }

    /**
     * Check the keys of a map that is read as an object.
     *
     * @param type    The type
     * @param keys    The names that its deserializer looks for
     * @param mapKeys The keys of the map
     * @param path    The path of the map
     * @throws SerdeException if a required key is missing
     */
    void check(Argument<?> type, Keys keys, Collection<String> mapKeys, String path) throws SerdeException {
        check(type, List.of(ColumnNode.Struct.names(keys)),
            name -> keys.caseInsensitive() ? mapKeys.stream().anyMatch(name::equalsIgnoreCase) : mapKeys.contains(name),
            name -> "The map in the column [" + path + "] has no key [" + name + "]");
    }

    private static String noColumn(String path, String name) {
        return "The file has no column [" + path(path, name) + "]";
    }

    /**
     * Check the columns for the constructor of a type. A property that is set in another way has a value
     * already, so it can be missing. Micronaut Serialization keeps that value, but sets a primitive to
     * zero if it has not generated a deserializer, as for Kotlin.
     *
     * @param type    The type
     * @param names   The names that its deserializer looks for
     * @param present Whether there is a value for a name
     * @param message Says that there is none
     * @throws SerdeException if a required value is missing
     */
    private void check(Argument<?> type, Collection<String> names, Predicate<String> present, UnaryOperator<String> message) throws SerdeException {
        Set<String> missing = names.stream().filter(present.negate()).collect(Collectors.toSet());
        if (missing.isEmpty()) {
            return;
        }
        BeanIntrospection<?> introspection;
        try {
            introspection = registry.introspections().getDeserializableIntrospection(type);
        } catch (IntrospectionException e) {
            // Its deserializer decides
            return;
        }
        for (Argument<?> argument : introspection.getConstructorArguments()) {
            AnnotationMetadata metadata = PropertyNames.metadata(introspection, argument);
            String name = name(introspection, argument, metadata);
            if (missing.contains(name) && isRequired(argument, metadata) && !isIgnored(argument, metadata)
                && Arrays.stream(metadata.stringValues(SerdeConfig.class, SerdeConfig.ALIASES)).noneMatch(present)) {
                throw new SerdeException(message.apply(name) + ", which [" + type.getType().getName()
                    + "] requires. Make the property nullable or give it a default value to read files without it");
            }
        }
    }

    /**
     * The name of a constructor parameter, for which the application can have a naming strategy of its own.
     */
    private String name(BeanIntrospection<?> introspection, Argument<?> argument, AnnotationMetadata metadata) throws SerdeException {
        Class<? extends PropertyNamingStrategy> strategy = metadata.<PropertyNamingStrategy>classValue(SerdeConfig.class, SerdeConfig.RUNTIME_NAMING)
            .or(() -> introspection.classValue(SerdeConfig.class, SerdeConfig.RUNTIME_NAMING))
            .orElse(null);
        return strategy == null || metadata.isPresent(SerdeConfig.class, SerdeConfig.PROPERTY)
            ? PropertyNames.name(introspection, argument.getName(), metadata)
            : registry.findNamingStrategy(strategy).translate(argument);
    }

    static String path(String parent, String name) {
        return parent.isEmpty() || name.isEmpty() ? parent + name : parent + "." + name;
    }

    private static boolean isIgnored(Argument<?> argument, AnnotationMetadata metadata) {
        return PropertyNames.isIgnored(metadata)
            || argument.getType().isAnnotationPresent(SerdeConfig.SerIgnored.SerType.class);
    }

    private static boolean isRequired(Argument<?> argument, AnnotationMetadata metadata) {
        return !argument.isNullable()
            && !metadata.hasStereotype("org.jspecify.annotations.Nullable")
            && !metadata.hasStereotype("io.micronaut.core.annotation.Nullable")
            && !metadata.hasStereotype("jakarta.annotation.Nullable")
            && !metadata.hasStereotype("javax.annotation.Nullable")
            && !metadata.hasStereotype("org.jetbrains.annotations.Nullable")
            && !argument.isOptional()
            && !OPTIONAL_PRIMITIVES.contains(argument.getType().getName())
            && metadata.stringValue(Bindable.class, "defaultValue").isEmpty();
    }
}
