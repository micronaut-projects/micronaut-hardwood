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
import io.micronaut.core.annotation.AnnotationUtil;
import io.micronaut.core.annotation.Internal;
import io.micronaut.hardwood.annotation.ParquetLogicalType;
import io.micronaut.hardwood.processor.ColumnType.Column;
import io.micronaut.hardwood.processor.ColumnType.FileReference;
import io.micronaut.hardwood.processor.ColumnType.ListOf;
import io.micronaut.hardwood.processor.ColumnType.Logical;
import io.micronaut.hardwood.processor.ColumnType.MapOf;
import io.micronaut.hardwood.processor.ColumnType.Physical;
import io.micronaut.hardwood.processor.ColumnType.Slot;
import io.micronaut.hardwood.processor.ColumnType.Struct;
import io.micronaut.hardwood.processor.ColumnType.VectorOf;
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
import java.util.EnumSet;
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

    private static final String LOCAL_DATE = "java.time.LocalDate";
    private static final String LOCAL_TIME = "java.time.LocalTime";
    private static final String LOCAL_DATE_TIME = "java.time.LocalDateTime";
    private static final String INSTANT = "java.time.Instant";
    private static final String OFFSET_DATE_TIME = "java.time.OffsetDateTime";
    private static final String ZONED_DATE_TIME = "java.time.ZonedDateTime";

    private static final Set<String> KEY_TYPES = Set.of(
        "java.lang.String",
        "java.lang.Byte",
        "java.lang.Short",
        "java.lang.Integer",
        "java.lang.Long",
        "java.util.UUID",
        LOCAL_DATE
    );

    private static final Set<String> TEMPORAL_TYPES = Set.of(
        LOCAL_DATE,
        LOCAL_TIME,
        LOCAL_DATE_TIME,
        INSTANT,
        OFFSET_DATE_TIME,
        ZONED_DATE_TIME
    );

    private static final Set<String> FLOAT_TYPES = Set.of("float", "java.lang.Float");

    private static final String STRING = "java.lang.String";
    private static final String BIG_DECIMAL = "java.math.BigDecimal";
    private static final String BIG_INTEGER = "java.math.BigInteger";

    private static final Set<String> OPTIONAL_PRIMITIVES = Set.of(
        "java.util.OptionalInt",
        "java.util.OptionalLong",
        "java.util.OptionalDouble"
    );

    private static final Set<String> UNIT_TYPES = Set.of(
        LOCAL_TIME,
        LOCAL_DATE_TIME,
        INSTANT,
        OFFSET_DATE_TIME,
        ZONED_DATE_TIME
    );

    private static final Set<PhysicalType> VECTOR_ELEMENTS = EnumSet.of(
        PhysicalType.BOOLEAN, PhysicalType.INT32, PhysicalType.INT64, PhysicalType.FLOAT, PhysicalType.DOUBLE);

    private static final List<String> PLATFORM_PACKAGES = List.of("java.", "javax.", "kotlin.", "scala.");

    private static final Set<String> OPTIONAL_VALUES = Set.of("java.util.Optional", "scala.Option");

    private static final String SCALA_ITERABLE = "scala.collection.Iterable";
    private static final String SCALA_MAP = "scala.collection.Map";

    private static final String JSON_NODE = "io.micronaut.json.tree.JsonNode";
    private static final String FILE_REFERENCE = "dev.hardwood.row.PqFile";

    private static final Set<String> TEXT_TYPES = Set.of(STRING, "java.lang.CharSequence");

    // Trees of any shape, which are beans as far as their methods go
    private static final Set<String> OTHER_JSON_NODES = Set.of(
        "com.fasterxml.jackson.core.TreeNode",
        "tools.jackson.core.TreeNode"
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
        if (SerdeShape.valueMember(root) != null) {
            throw failure("is written as the value of a single member (@JsonValue), so it has no columns");
        }
        return nested(root, () -> columns(root));
    }

    private List<Column> columns(ClassElement type) {
        List<Column> columns = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<Integer> fieldIds = new HashSet<>();
        // Resolved again rather than taken from the element's cached list, which can be older than the
        // names Micronaut Serialization's own visitor adds to the properties
        for (PropertyElement property : type.getBeanProperties(PropertyElementQuery.of(type))) {
            ClassElement propertyType = property.getReadType().orElseGet(property::getGenericType);
            if (!SerdeShape.isWritten(property, propertyType)) {
                continue;
            }
            path.addLast(property.getName());
            if (SerdeShape.isSelected(type, property)) {
                String name = columnName(type, property);
                if (!names.add(name)) {
                    throw failure("has the column name [" + name + "], which another property has too");
                }
                Slot slot = column(type, property, propertyType);
                if (slot.fieldId() != null && !fieldIds.add(slot.fieldId())) {
                    throw failure("has the field id " + slot.fieldId() + ", which another property has too");
                }
                columns.add(new Column(property.getName(), name, slot));
            }
            path.removeLast();
        }
        if (columns.isEmpty()) {
            throw typeFailure(type, ", which has no properties to write");
        }
        return columns;
    }

    private Slot column(ClassElement type, PropertyElement property, ClassElement propertyType) {
        requireSupported(SerdeShape.unsupported(property.getAnnotationMetadata(), isTemporal(propertyType)));
        Slot slot = slot(property, propertyType);
        return !slot.optional() && SerdeShape.canOmit(type, property, propertyType) ? slot.asOptional() : slot;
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
        FieldOptions declared = declaration == null ? FieldOptions.NONE : FieldOptions.of(declaration.getAnnotationMetadata());
        // For an array of primitives in Kotlin, such as ByteArray?, only the metadata says that it is nullable
        boolean nullable = declaration != null && (declaration.isNullable() || declaration.hasStereotype(AnnotationUtil.NULLABLE));
        return slot(declared.or(FieldOptions.of(type.getAnnotationMetadata())), nullable, type);
    }

    private Slot slot(FieldOptions options, boolean nullable, ClassElement type) {
        ClassElement optionalValue = optionalValue(type);
        if (optionalValue != null) {
            if (optionalValue(optionalValue) != null || isOptionalPrimitive(optionalValue)) {
                throw failure("is an optional of an optional, and a column cannot tell which of them is empty");
            }
            return slot(options.or(FieldOptions.of(optionalValue.getAnnotationMetadata())), true, optionalValue).asOptional();
        }
        SerdeShape.ValueMember valueMember = isPlatformType(type) || type.isArray() || type.isPrimitive() ? null : SerdeShape.valueMember(type);
        if (valueMember != null) {
            requireSupported(SerdeShape.unsupported(type));
            requireSupported(SerdeShape.unsupported(valueMember.metadata(), isTemporal(valueMember.type())));
            Slot value = nested(type, () -> slot(
                options.or(FieldOptions.of(valueMember.metadata())), valueMember.element().isNullable(), valueMember.type()));
            return nullable || type.isNullable() ? value.asOptional() : value;
        }
        boolean optional = isReference(type) && (nullable || type.isNullable()) || isOptionalPrimitive(type);
        ColumnType columnType = columnType(type, options);
        return new Slot(columnType, optional, fieldId(options), storage(columnType, type, options));
    }

    private @Nullable Integer fieldId(FieldOptions options) {
        Integer fieldId = options.fieldId();
        if (fieldId != null && fieldId < 0) {
            throw failure("has the field id " + fieldId + ", which is negative");
        }
        return fieldId;
    }

    private Storage storage(ColumnType columnType, ClassElement type, FieldOptions options) {
        Storage storage = options.storage();
        if (columnType instanceof Physical || columnType instanceof Logical) {
            requireSupported(storage.unsupported(columnType));
            return storage;
        }
        // The component of an array has taken it over
        if (!type.isArray() && !storage.isDefault()) {
            throw failure("sets an encoding or a Bloom filter, which only a column with a single value has");
        }
        return Storage.DEFAULT;
    }

    private ColumnType columnType(ClassElement type, FieldOptions options) {
        requireApplicable(type, options);
        if (type.isArray()) {
            ClassElement component = type.fromArray();
            if (!component.isArray() && component.getName().equals("byte")) {
                return binary(options);
            }
            return list(slot(options.ofComponent(), component.isNullable(), component), options);
        }
        if (options.logicalType() == ParquetLogicalType.JSON || type.getName().equals(JSON_NODE)) {
            return new Logical(LogicalType.json());
        }
        if (type.getName().equals(FILE_REFERENCE)) {
            return new FileReference();
        }
        ColumnType leaf = leaf(type, options);
        if (leaf != null) {
            return leaf;
        }
        if (type.getName().equals("java.lang.Iterable")) {
            return nested(type, () -> list(slot(null, typeArgument(type, Iterable.class.getName(), "T")), options));
        }
        if (!isPlatformType(type) && !type.isPrimitive()) {
            requireSupported(SerdeShape.unsupported(type));
        }
        return group(type, options);
    }

    /**
     * The column of a collection, a map or a type with properties.
     */
    private ColumnType group(ClassElement type, FieldOptions options) {
        if (type.isAssignable(Collection.class)) {
            return nested(type, () -> list(slot(null, typeArgument(type, Collection.class.getName(), "E")), options));
        }
        if (type.isAssignable(Map.class)) {
            return nested(type, () -> map(type, Map.class.getName()));
        }
        // A map of Scala is also an iterable
        if (type.isAssignable(SCALA_MAP)) {
            return nested(type, () -> map(type, SCALA_MAP));
        }
        if (type.isAssignable(SCALA_ITERABLE)) {
            return nested(type, () -> list(slot(null, typeArgument(type, SCALA_ITERABLE, "A")), options));
        }
        if (!hasProperties(type)) {
            throw typeFailure(type, ", which has no Parquet column type");
        }
        return nested(type, () -> new Struct(columns(type)));
    }

    private static boolean hasProperties(ClassElement type) {
        return !type.isPrimitive() && !isPlatformType(type) && !type.isAssignable(Iterable.class)
            && !type.getName().equals(FILE_REFERENCE) && OTHER_JSON_NODES.stream().noneMatch(type::isAssignable);
    }

    private static ColumnType binary(FieldOptions options) {
        return switch (options.logicalType()) {
            case BSON -> new Logical(LogicalType.bson());
            case GEOMETRY -> new Logical(LogicalType.geometry(options.crs()));
            case GEOGRAPHY -> new Logical(LogicalType.geography(options.crs(), null));
            case null, default -> new Physical(PhysicalType.BYTE_ARRAY);
        };
    }

    private ColumnType list(Slot element, FieldOptions options) {
        Integer dimensions = options.dimensions();
        if (dimensions == null) {
            return new ListOf(element);
        }
        if (dimensions <= 0) {
            throw failure("has " + dimensions + " dimensions. A vector has at least one");
        }
        boolean supported = switch (element.type()) {
            case Physical physical -> VECTOR_ELEMENTS.contains(physical.type());
            case Logical logical -> logical.type() instanceof LogicalType.Float16Type;
            default -> false;
        };
        if (element.optional() || !supported) {
            throw failure("sets dimensions, but its elements are not a required boolean, int, long, float or double");
        }
        return new VectorOf(element, dimensions);
    }

    private MapOf map(ClassElement type, String declaringType) {
        return new MapOf(key(typeArgument(type, declaringType, "K")), slot(null, typeArgument(type, declaringType, "V")));
    }

    private Slot key(ClassElement type) {
        boolean supported = !type.isArray()
            && (SerdeShape.isEnum(type) && SerdeShape.valueMember(type) == null || KEY_TYPES.contains(type.getName()));
        FieldOptions options = FieldOptions.of(type.getAnnotationMetadata());
        ColumnType leaf = supported ? columnType(type, options) : null;
        if (leaf == null) {
            throw failure("is a map with keys of type [" + type.getName() + "[]".repeat(type.getArrayDimensions())
                + "]. Supported are strings, enums without @JsonValue, integers, UUID and LocalDate");
        }
        return new Slot(leaf, false, fieldId(options), storage(leaf, type, options));
    }

    /**
     * Rejects options that the type does not have, because ignoring them would hide a mistake.
     */
    private void requireApplicable(ClassElement type, FieldOptions options) {
        boolean bytes = type.isArray() && type.getArrayDimensions() == 1 && type.getName().equals("byte");
        boolean array = type.isArray() && !bytes;
        String name = type.isArray() ? "" : type.getName();
        boolean decimal = name.equals(BIG_DECIMAL) || name.equals(BIG_INTEGER);
        // The component of an array checks the options it takes over
        if (!decimal && !array && (options.precision() != null || options.scale() != null)) {
            throw failure("sets a precision or scale, which only a BigDecimal or BigInteger has");
        }
        if (options.unit() != null && !array && !UNIT_TYPES.contains(name)) {
            throw failure("sets a time unit, which only a time or timestamp has");
        }
        boolean list = array || type.isAssignable(Collection.class) || name.equals("java.lang.Iterable")
            || type.isAssignable(SCALA_ITERABLE) && !type.isAssignable(SCALA_MAP);
        if (options.dimensions() != null && (bytes || !list)) {
            throw failure("sets dimensions, which only an array or collection has");
        }
        if (!array) {
            requireSupported(unsupportedLogicalType(type, options, bytes));
        }
    }

    private static @Nullable String unsupportedLogicalType(ClassElement type, FieldOptions options, boolean bytes) {
        ParquetLogicalType logicalType = options.logicalType();
        if (options.crs() != null && logicalType != ParquetLogicalType.GEOMETRY && logicalType != ParquetLogicalType.GEOGRAPHY) {
            return "sets a coordinate reference system, which only the logical types GEOMETRY and GEOGRAPHY have";
        }
        return switch (logicalType) {
            case BSON, GEOMETRY, GEOGRAPHY -> bytes ? null : "sets the logical type " + logicalType + ", which only a byte[] can have";
            case FLOAT16 -> FLOAT_TYPES.contains(type.getName()) ? null : "sets the logical type FLOAT16, which only a float can have";
            case JSON -> !bytes && canBeJson(type) ? null : "sets the logical type JSON, which only text, a map or a type with properties can have";
            case null, default -> null;
        };
    }

    private static boolean canBeJson(ClassElement type) {
        return TEXT_TYPES.contains(type.getName()) || type.getName().equals(JSON_NODE) || type.isAssignable(Map.class) || type.isAssignable(SCALA_MAP)
            || !SerdeShape.isEnum(type) && !type.isAssignable(SCALA_ITERABLE) && hasProperties(type);
    }

    private ColumnType decimal(ClassElement type, FieldOptions options) {
        Integer precision = options.precision();
        if (precision == null) {
            throw typeFailure(type, " without a precision. Set it with @ParquetField(precision = ...)");
        }
        int scale = options.scale() == null ? 0 : options.scale();
        if (precision <= 0 || scale < 0 || scale > precision) {
            throw failure("has precision " + precision + " and scale " + scale + ". The precision has to be positive and the scale between zero and the precision");
        }
        if (scale != 0 && type.getName().equals(BIG_INTEGER)) {
            throw failure("sets a scale, which a BigInteger does not have");
        }
        return new Logical(LogicalType.decimal(precision, scale));
    }

    private @Nullable ColumnType leaf(ClassElement type, FieldOptions options) {
        if (SerdeShape.isEnum(type)) {
            requireSupported(SerdeShape.unsupported(type));
            return new Logical(LogicalType.enumType());
        }
        LogicalType.TimeUnit unit = options.unit() == null ? LogicalType.TimeUnit.MICROS : options.unit();
        return switch (type.getName()) {
            case "boolean", "java.lang.Boolean" -> new Physical(PhysicalType.BOOLEAN);
            case "byte", "java.lang.Byte" -> new Logical(LogicalType.intType(8, true));
            case "short", "java.lang.Short" -> new Logical(LogicalType.intType(16, true));
            case "int", "java.lang.Integer", "java.util.OptionalInt" -> new Physical(PhysicalType.INT32);
            case "long", "java.lang.Long", "java.util.OptionalLong", "java.time.Duration" -> new Physical(PhysicalType.INT64);
            case "float", "java.lang.Float" -> options.logicalType() == ParquetLogicalType.FLOAT16
                ? new Logical(LogicalType.float16())
                : new Physical(PhysicalType.FLOAT);
            case "double", "java.lang.Double", "java.util.OptionalDouble" -> new Physical(PhysicalType.DOUBLE);
            case "char", "java.lang.Character", STRING, "java.lang.CharSequence" -> new Logical(LogicalType.string());
            case BIG_DECIMAL, BIG_INTEGER -> decimal(type, options);
            case "java.util.UUID" -> new Logical(LogicalType.uuid());
            case LOCAL_DATE -> new Logical(LogicalType.date());
            case LOCAL_TIME -> new Logical(LogicalType.time(false, unit));
            case LOCAL_DATE_TIME -> new Logical(LogicalType.timestamp(false, unit));
            case INSTANT, OFFSET_DATE_TIME, ZONED_DATE_TIME ->
                new Logical(LogicalType.timestamp(true, unit));
            default -> null;
        };
    }

    private String columnName(ClassElement type, PropertyElement property) {
        String name = property.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
            .orElseGet(() -> translatedName(type, property));
        if (name.isEmpty()) {
            throw failure("has an empty column name");
        }
        return name;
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
        return type.isArray() || !OPTIONAL_VALUES.contains(type.getName()) ? null : type.getFirstTypeArgument().orElse(null);
    }

    private static boolean isOptionalPrimitive(ClassElement type) {
        return !type.isArray() && OPTIONAL_PRIMITIVES.contains(type.getName());
    }

    private static boolean isTemporal(ClassElement type) {
        ClassElement optionalValue = optionalValue(type);
        ClassElement valueType = optionalValue == null ? type : optionalValue;
        return !valueType.isArray() && TEMPORAL_TYPES.contains(valueType.getName());
    }

    private static boolean isReference(ClassElement type) {
        return type.isArray() || !type.isPrimitive();
    }

    private ClassElement typeArgument(ClassElement type, String declaringType, String name) {
        ClassElement argument = type.getTypeArguments(declaringType).get(name);
        if (argument == null) {
            throw typeFailure(type, " without type arguments");
        }
        return argument;
    }

    private static boolean isPlatformType(ClassElement type) {
        return PLATFORM_PACKAGES.stream().anyMatch(type.getName()::startsWith);
    }

    private ProcessingException typeFailure(ClassElement type, String problem) {
        return failure("has type [" + type.getName() + "]" + problem);
    }

    private ProcessingException failure(String reason) {
        String subject = path.isEmpty() ? "the type" : "property [" + String.join(".", path) + "]";
        return new ProcessingException(root, "Cannot generate the Parquet schema of [" + root.getName() + "]: " + subject + " " + reason);
    }
}
