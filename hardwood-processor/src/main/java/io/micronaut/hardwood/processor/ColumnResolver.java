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
import io.micronaut.hardwood.processor.ColumnType.Column;
import io.micronaut.hardwood.processor.ColumnType.ListOf;
import io.micronaut.hardwood.processor.ColumnType.Logical;
import io.micronaut.hardwood.processor.ColumnType.MapOf;
import io.micronaut.hardwood.processor.ColumnType.Physical;
import io.micronaut.hardwood.processor.ColumnType.Slot;
import io.micronaut.hardwood.processor.ColumnType.Struct;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.inject.ast.PropertyElementQuery;
import io.micronaut.inject.ast.TypedElement;
import io.micronaut.inject.processing.ProcessingException;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Derives the columns of a type from its properties.
 *
 * <p>The columns are the properties Micronaut Serialization writes, under the names it writes them, so
 * that the keys the encoder receives are the columns of the schema.</p>
 */
@Internal
final class ColumnResolver {

    private static final Set<String> KEY_TYPES = Set.of(
        "java.lang.String",
        "java.lang.Byte",
        "java.lang.Short",
        "java.lang.Integer",
        "java.lang.Long",
        "java.util.UUID",
        "java.time.LocalDate"
    );

    private static final Set<String> TEMPORAL_TYPES = Set.of(
        "java.time.LocalDate",
        "java.time.LocalTime",
        "java.time.LocalDateTime",
        "java.time.Instant",
        "java.time.OffsetDateTime",
        "java.time.ZonedDateTime"
    );

    // Ends types whose type arguments grow at each level, such as Grow<T>(Grow<List<T>> next)
    private static final int MAX_DEPTH = 32;

    private final ClassElement root;
    private final Deque<String> path = new ArrayDeque<>();
    private final Deque<String> enclosingTypes = new ArrayDeque<>();

    ColumnResolver(ClassElement root) {
        this.root = root;
    }

    /**
     * Resolve the columns of the root type.
     *
     * @return The columns in declaration order
     * @throws ProcessingException If a property has no Parquet representation
     */
    List<Column> resolve() {
        requireSupported(SerdeShape.unsupported(root));
        return nested(root, () -> columns(root));
    }

    private List<Column> columns(ClassElement type) {
        List<Column> columns = new ArrayList<>();
        Set<String> names = new HashSet<>();
        // Resolved again rather than taken from the element's cached list, which can be older than the
        // names Micronaut Serialization's own visitor adds to the properties
        List<PropertyElement> properties = type.getBeanProperties(PropertyElementQuery.of(type));
        // With a naming strategy, the serialization processor names every property when it visits the type
        boolean visited = type.isPresent(SerdeConfig.class, SerdeConfig.NAMING)
            && properties.stream().allMatch(property -> property.isPresent(SerdeConfig.class, SerdeConfig.PROPERTY));
        for (PropertyElement property : properties) {
            ClassElement propertyType = property.getReadType().orElseGet(property::getGenericType);
            if (!SerdeShape.isWritten(property, propertyType)) {
                continue;
            }
            path.addLast(property.getName());
            String translatedName = translatedName(type, property);
            if (SerdeShape.isSelected(type, property, visited)) {
                String name = property.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY).orElse(translatedName);
                if (!names.add(name)) {
                    throw failure("has the column name [" + name + "], which another property has too");
                }
                columns.add(new Column(name, column(type, property, propertyType)));
            }
            path.removeLast();
        }
        if (columns.isEmpty()) {
            throw failure("has type [" + type.getName() + "], which has no properties to write");
        }
        return columns;
    }

    private Slot column(ClassElement type, PropertyElement property, ClassElement propertyType) {
        ClassElement optionalValue = optionalValue(propertyType);
        ClassElement valueType = optionalValue == null ? propertyType : optionalValue;
        requireSupported(SerdeShape.unsupported(property, !valueType.isArray() && TEMPORAL_TYPES.contains(valueType.getName())));
        Slot slot = slot(property, propertyType);
        return !slot.optional() && SerdeShape.canOmit(type, property, propertyType) ? new Slot(slot.type(), true) : slot;
    }

    private void requireSupported(@Nullable String reason) {
        if (reason != null) {
            throw failure(reason);
        }
    }

    private <T> T nested(ClassElement type, Supplier<T> resolution) {
        String signature = signature(type, 0);
        if (enclosingTypes.contains(signature)) {
            throw failure("refers back to [" + type.getName() + "]. A Parquet schema has a fixed depth, so a type cannot contain itself");
        }
        if (enclosingTypes.size() == MAX_DEPTH) {
            throw failure("is nested more than " + MAX_DEPTH + " levels deep");
        }
        enclosingTypes.addLast(signature);
        T result = resolution.get();
        enclosingTypes.removeLast();
        return result;
    }

    private static String signature(ClassElement type, int depth) {
        String name = type.getName() + "[]".repeat(type.getArrayDimensions());
        return depth == MAX_DEPTH || type.getTypeArguments().isEmpty() ? name : type.getTypeArguments().values().stream()
            .map(argument -> signature(argument, depth + 1))
            .collect(Collectors.joining(",", name + "<", ">"));
    }

    private Slot slot(@Nullable TypedElement declaration, ClassElement type) {
        ClassElement optionalValue = optionalValue(type);
        if (optionalValue != null) {
            return new Slot(columnType(optionalValue), true);
        }
        boolean nullable = isReference(type)
            && (type.isNullable() || declaration != null && declaration.isNullable());
        return new Slot(columnType(type), nullable);
    }

    private ColumnType columnType(ClassElement type) {
        if (type.isArray()) {
            ClassElement component = type.fromArray();
            if (!component.isArray() && component.getName().equals("byte")) {
                return new Physical(PhysicalType.BYTE_ARRAY);
            }
            return new ListOf(slot(null, component));
        }
        ColumnType leaf = leaf(type);
        if (leaf != null) {
            return leaf;
        }
        if (type.getName().equals("java.lang.Iterable")) {
            return nested(type, () -> new ListOf(slot(null, typeArgument(type, Iterable.class, "T"))));
        }
        if (!isPlatformType(type) && !type.isPrimitive()) {
            requireSupported(SerdeShape.unsupported(type));
        }
        if (type.isAssignable(Collection.class)) {
            return nested(type, () -> new ListOf(slot(null, typeArgument(type, Collection.class, "E"))));
        }
        if (type.isAssignable(Map.class)) {
            return nested(type, () -> new MapOf(
                keyType(typeArgument(type, Map.class, "K")),
                slot(null, typeArgument(type, Map.class, "V"))
            ));
        }
        if (type.isPrimitive() || isPlatformType(type) || type.isAssignable(Iterable.class)) {
            throw failure("has type [" + type.getName() + "], which has no Parquet column type");
        }
        return nested(type, () -> new Struct(columns(type)));
    }

    private ColumnType keyType(ClassElement type) {
        boolean supported = !type.isArray() && (SerdeShape.isEnum(type) || KEY_TYPES.contains(type.getName()));
        ColumnType leaf = supported ? leaf(type) : null;
        if (leaf == null) {
            throw failure("is a map with keys of type [" + type.getName() + "[]".repeat(type.getArrayDimensions()) + "]. Supported are strings, enums, integers, UUID and LocalDate");
        }
        return leaf;
    }

    private @Nullable ColumnType leaf(ClassElement type) {
        if (SerdeShape.isEnum(type)) {
            requireSupported(SerdeShape.unsupported(type));
            return new Logical(LogicalType.enumType());
        }
        return switch (type.getName()) {
            case "boolean", "java.lang.Boolean" -> new Physical(PhysicalType.BOOLEAN);
            case "byte", "java.lang.Byte" -> new Logical(LogicalType.intType(8, true));
            case "short", "java.lang.Short" -> new Logical(LogicalType.intType(16, true));
            case "int", "java.lang.Integer", "java.util.OptionalInt" -> new Physical(PhysicalType.INT32);
            case "long", "java.lang.Long", "java.util.OptionalLong" -> new Physical(PhysicalType.INT64);
            case "float", "java.lang.Float" -> new Physical(PhysicalType.FLOAT);
            case "double", "java.lang.Double", "java.util.OptionalDouble" -> new Physical(PhysicalType.DOUBLE);
            case "char", "java.lang.Character", "java.lang.String", "java.lang.CharSequence" -> new Logical(LogicalType.string());
            case "java.util.UUID" -> new Logical(LogicalType.uuid());
            case "java.time.LocalDate" -> new Logical(LogicalType.date());
            case "java.time.LocalTime" -> new Logical(LogicalType.time(false, LogicalType.TimeUnit.MICROS));
            case "java.time.LocalDateTime" -> new Logical(LogicalType.timestamp(false, LogicalType.TimeUnit.MICROS));
            case "java.time.Instant", "java.time.OffsetDateTime", "java.time.ZonedDateTime" ->
                new Logical(LogicalType.timestamp(true, LogicalType.TimeUnit.MICROS));
            default -> null;
        };
    }

    /**
     * The name the naming strategy gives a property. The serialization processor resolves the strategy of
     * the types it visits, but not of a nested type that was compiled earlier or is visited later.
     */
    private String translatedName(ClassElement type, PropertyElement property) {
        String strategy = property.stringValue(SerdeConfig.class, SerdeConfig.NAMING)
            .or(() -> type.stringValue(SerdeConfig.class, SerdeConfig.NAMING))
            .orElse(null);
        if (strategy == null) {
            return property.getName();
        }
        PropertyNamingStrategy namingStrategy = PropertyNamingStrategy.forName(strategy).orElse(null);
        if (namingStrategy != null) {
            return namingStrategy.translate(property);
        }
        if (property.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY).isPresent()) {
            return property.getName();
        }
        throw failure("is named by [" + strategy + "], a custom naming strategy that cannot be evaluated at compile time. Name the property explicitly");
    }

    private static @Nullable ClassElement optionalValue(ClassElement type) {
        if (type.isArray()) {
            return null;
        }
        return switch (type.getName()) {
            case "java.util.Optional" -> type.getFirstTypeArgument().orElse(null);
            case "java.util.OptionalInt", "java.util.OptionalLong", "java.util.OptionalDouble" -> type;
            default -> null;
        };
    }

    private static boolean isReference(ClassElement type) {
        return type.isArray() || !type.isPrimitive();
    }

    private ClassElement typeArgument(ClassElement type, Class<?> declaringType, String name) {
        ClassElement argument = type.getTypeArguments(declaringType).get(name);
        if (argument == null) {
            throw failure("has type [" + type.getName() + "] without type arguments");
        }
        return argument;
    }

    private static boolean isPlatformType(ClassElement type) {
        return type.getName().startsWith("java.") || type.getName().startsWith("javax.") || type.getName().startsWith("kotlin.");
    }

    private ProcessingException failure(String reason) {
        String subject = path.isEmpty() ? "the type" : "property [" + String.join(".", path) + "]";
        return new ProcessingException(root, "Cannot generate the Parquet schema of [" + root.getName() + "]: " + subject + " " + reason);
    }
}
