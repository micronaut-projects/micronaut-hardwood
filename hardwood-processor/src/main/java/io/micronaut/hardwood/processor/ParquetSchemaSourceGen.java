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
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ColumnEncoding;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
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
import io.micronaut.inject.processing.ProcessingException;
import io.micronaut.inject.visitor.VisitorContext;
import io.micronaut.sourcegen.model.ClassDef;
import io.micronaut.sourcegen.model.ClassTypeDef;
import io.micronaut.sourcegen.model.ExpressionDef;
import io.micronaut.sourcegen.model.FieldDef;
import io.micronaut.sourcegen.model.LambdaDef;
import io.micronaut.sourcegen.model.MethodDef;
import io.micronaut.sourcegen.model.StatementDef;
import io.micronaut.sourcegen.model.TypeDef;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Generates the {@link ParquetSchemaDefinition} of a type from its resolved columns.
 */
@Internal
final class ParquetSchemaSourceGen {

    static final String SCHEMA_FIELD = "SCHEMA";
    // In lower case, so that it is never the name of a constant
    private static final String TYPE_FIELD = "type";
    private static final String CREATE_METHOD = "createSchema";
    private static final String PRIMITIVE_METHOD = "primitive";
    private static final String CLASS_SUFFIX = "ParquetSchema";

    private static final ClassTypeDef ARGUMENT = ClassTypeDef.of(Argument.class);
    private static final ClassTypeDef FILE_SCHEMA = ClassTypeDef.of(FileSchema.class);
    private static final ClassTypeDef PHYSICAL_TYPE = ClassTypeDef.of(PhysicalType.class);
    private static final ClassTypeDef LOGICAL_TYPE = ClassTypeDef.of(LogicalType.class);
    private static final ClassTypeDef TIME_UNIT = ClassTypeDef.of(LogicalType.TimeUnit.class);
    private static final ClassTypeDef EDGE_INTERPOLATION = ClassTypeDef.of(LogicalType.EdgeInterpolationAlgorithm.class);
    private static final ClassTypeDef COLUMN_ENCODING = ClassTypeDef.of(ColumnEncoding.class);
    private static final ClassTypeDef REPETITION = ClassTypeDef.of(RepetitionType.class);

    private final ClassTypeDef consumer;
    private final VisitorContext.Language language;

    /**
     * @param consumer The type {@link Consumer} as the compiler knows it, because the older SourceGen that the
     *                 compilers for Python and Scala come with cannot write a lambda for a Java class
     * @param language The language of the type
     */
    ParquetSchemaSourceGen(ClassElement consumer, VisitorContext.Language language) {
        this.consumer = ClassTypeDef.of(consumer);
        this.language = language;
    }

    /**
     * The name of the class generated for a type. That of a nested type keeps the {@code $} of its binary
     * name, so that {@code Outer.Inner} and a type {@code Outer_Inner} do not get the same one.
     *
     * @param element The type
     * @return The qualified class name
     */
    static String generatedClassName(ClassElement element) {
        return element.getName() + CLASS_SUFFIX;
    }

    /**
     * Generate the schema definition.
     *
     * @param element    The type
     * @param schemaName The schema name
     * @param columns    The columns
     * @return The class to write
     */
    ClassDef generate(ClassElement element, String schemaName, List<Column> columns) {
        String className = generatedClassName(element);
        ClassTypeDef type = ClassTypeDef.of(className);
        // The schema is built in a method: a lambda in a static initializer gets a name the JVM rejects
        // when the class is written as bytecode
        MethodDef createSchema = MethodDef.builder(CREATE_METHOD)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(FileSchema.class)
            .buildStatic(parameters -> schema(schemaName, columns).returning());
        FieldDef schemaField = FieldDef.builder(SCHEMA_FIELD)
            .ofType(FILE_SCHEMA)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The schema of {@link " + element.getCanonicalName() + "}.")
            .initializer(type.invokeStatic(createSchema))
            .build();
        TypeDef elementType = TypeDef.erasure(element);
        TypeDef argumentType = TypeDef.parameterized(Argument.class, elementType);
        FieldDef typeField = FieldDef.builder(unique(TYPE_FIELD, typeNames(element)))
            .ofType(argumentType)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer(ARGUMENT.invokeStatic(method(Argument.class, "of", Class.class), ExpressionDef.constant(elementType)))
            .build();
        ClassDef.ClassDefBuilder definition = ClassDef.builder(className)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("The Parquet schema of {@link " + element.getCanonicalName() + "}.")
            .addAnnotation(Singleton.class)
            .addSuperinterface(TypeDef.parameterized(ParquetSchemaDefinition.class, elementType))
            .addField(schemaField)
            .addField(typeField)
            .addMethod(MethodDef.builder("type")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(argumentType)
                .build((self, parameters) -> type.getStaticField(typeField).returning()))
            .addMethod(MethodDef.builder("schema")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(FileSchema.class)
                .build((self, parameters) -> type.getStaticField(schemaField).returning()))
            .addMethod(createSchema);
        constants(element, columns).forEach((constant, column) -> definition.addField(FieldDef.builder(constant)
            .ofType(TypeDef.STRING)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The name of a column.")
            .initializer(ExpressionDef.constant(language == VisitorContext.Language.KOTLIN ? KotlinConstants.placeholder(column) : column))
            .build()));
        Map<String, Storage> storage = storage(element, columns);
        if (!storage.isEmpty()) {
            definition.addMethod(MethodDef.builder("configure")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .addParameter("config", WriterConfig.Builder.class)
                .returns(WriterConfig.Builder.class)
                .build((self, parameters) -> configure(parameters.getFirst(), storage).returning()));
        }
        return definition.build();
    }

    /**
     * The simple names of the type and of the types that enclose it. The generated class refers to them, so
     * no field can have such a name: Kotlin would take {@code URL} for the field.
     */
    private static Set<String> typeNames(ClassElement element) {
        return new HashSet<>(List.of(element.getSimpleName().split("\\$")));
    }

    /**
     * Name the constants for the columns after the properties, because a column name can be any text. A
     * name that is taken gets an underscore at the end. That includes the names of the type.
     *
     * <p>A column of a struct has a constant with its path, as filters need it. The columns of the type itself
     * choose their names first, so that a nested one cannot change them. A path that two nodes of the schema
     * share, because a name can have a dot, does not lead to either of them, so it has no constant.</p>
     *
     * @param element The type
     * @param columns The columns of the type
     * @return The names or paths of the columns by the names of their constants
     */
    private static Map<String, String> constants(ClassElement element, List<Column> columns) {
        Set<String> taken = typeNames(element);
        taken.add(SCHEMA_FIELD);
        Map<String, String> constants = new LinkedHashMap<>();
        columns.forEach(column -> constants.put(unique(constantName(column.property()), taken), column.name()));
        Map<String, String> nested = new LinkedHashMap<>();
        columns.forEach(column -> nestedConstants(constantName(column.property()), column.name(), column.slot().type(),
            (name, path) -> nested.put(unique(name, taken), path)));
        Map<String, Integer> uses = new HashMap<>();
        columns.forEach(column -> collectStorage(column.name(), column.slot(), (path, storage) -> uses.merge(path, 1, Integer::sum)));
        nested.forEach((constant, path) -> {
            if (uses.get(path) == 1) {
                constants.put(constant, path);
            }
        });
        return constants;
    }

    private static String unique(String name, Set<String> taken) {
        String constant = name;
        while (!taken.add(constant)) {
            constant += "_";
        }
        return constant;
    }

    /**
     * Filters do not take a column inside a list or map, so only those of structs have a constant.
     */
    private static void nestedConstants(String constant, String path, ColumnType type, BiConsumer<String, String> add) {
        if (type instanceof Struct struct) {
            for (Column column : struct.columns()) {
                String nested = constant + "_" + constantName(column.property());
                String nestedPath = path + "." + column.name();
                add.accept(nested, nestedPath);
                nestedConstants(nested, nestedPath, column.slot().type(), add);
            }
        }
    }

    private static String constantName(String property) {
        StringBuilder constant = new StringBuilder();
        // The name of a Kotlin property can have characters that Java does not allow
        NameUtils.environmentName(property).codePoints()
            .map(character -> Character.isJavaIdentifierPart(character) ? character : '_')
            .forEach(constant::appendCodePoint);
        if (constant.codePoints().noneMatch(Character::isLetterOrDigit)) {
            // Such as "__", of which nothing is left
            return "COLUMN";
        }
        if (!Character.isJavaIdentifierStart(constant.codePointAt(0))) {
            constant.insert(0, '_');
        }
        return constant.toString();
    }

    /**
     * Find the leaves that are not stored in the default way.
     *
     * @param element The type
     * @param columns The columns
     * @return How the leaves are stored, by the paths that Hardwood knows them by
     */
    private static Map<String, Storage> storage(ClassElement element, List<Column> columns) {
        Map<String, Storage> storage = new LinkedHashMap<>();
        columns.forEach(column -> collectStorage(column.name(), column.slot(), (path, setting) -> {
            // A name can have a dot, which makes it look like the path of a nested column
            Storage other = storage.putIfAbsent(path, setting);
            if (other != null && !(other.isDefault() && setting.isDefault())) {
                throw new ProcessingException(element, "Cannot generate the Parquet schema of [" + element.getName()
                    + "]: there are two columns with the path [" + path + "], so neither can have an encoding or a Bloom filter");
            }
        }));
        storage.values().removeIf(Storage::isDefault);
        return storage;
    }

    private static void collectStorage(String path, Slot slot, BiConsumer<String, Storage> storage) {
        storage.accept(path, slot.storage());
        switch (slot.type()) {
            case Struct struct -> struct.columns().forEach(column -> collectStorage(path + "." + column.name(), column.slot(), storage));
            case ListOf list -> collectElementStorage(path, list.element(), storage);
            case VectorOf vector -> collectElementStorage(path, vector.element(), storage);
            case MapOf map -> {
                String entries = path + ".key_value";
                storage.accept(entries, Storage.DEFAULT);
                collectStorage(entries + ".key", map.key(), storage);
                collectStorage(entries + ".value", map.value(), storage);
            }
            case FileReference ignored -> FileReference.CHILDREN.forEach(child -> storage.accept(path + "." + child, Storage.DEFAULT));
            default -> {
                // a leaf has nothing below it
            }
        }
    }

    private static void collectElementStorage(String path, Slot element, BiConsumer<String, Storage> storage) {
        String elements = path + ".list";
        storage.accept(elements, Storage.DEFAULT);
        collectStorage(elements + ".element", element, storage);
    }

    private static ExpressionDef configure(ExpressionDef config, Map<String, Storage> storage) {
        ExpressionDef chain = config;
        for (Map.Entry<String, Storage> column : storage.entrySet()) {
            ExpressionDef path = ExpressionDef.constant(column.getKey());
            ColumnEncoding encoding = column.getValue().encoding();
            if (encoding != null && encoding != ColumnEncoding.AUTO) {
                chain = chain.invoke(method(WriterConfig.Builder.class, "columnEncoding", String.class, ColumnEncoding.class),
                    path, COLUMN_ENCODING.getStaticField(encoding.name(), COLUMN_ENCODING));
            }
            if (column.getValue().hasBloomFilter()) {
                chain = chain.invoke(method(WriterConfig.Builder.class, "bloomFilter", String.class), path);
            }
        }
        return chain;
    }

    private ExpressionDef schema(String schemaName, List<Column> columns) {
        ExpressionDef builder = FILE_SCHEMA.invokeStatic(method(FileSchema.class, "builder", String.class), ExpressionDef.constant(schemaName));
        for (Column column : columns) {
            builder = declare(builder, FileSchema.Builder.class, column.name(), column.slot(), 0);
        }
        return builder.invoke(method(FileSchema.Builder.class, "build"));
    }

    /**
     * Declare a column, list element, map key or map value on one of Hardwood's builders.
     *
     * @param target The builder
     * @param owner  The type of the builder
     * @param name   The column name, or null where the format fixes the name
     * @param slot   The value to declare
     * @param depth  The nesting depth, which keeps the names of nested lambda parameters apart
     * @return The declaration
     */
    private ExpressionDef declare(ExpressionDef target,
                                  Class<?> owner,
                                  @Nullable String name,
                                  Slot slot,
                                  int depth) {
        ColumnType type = slot.type();
        Integer fieldId = slot.fieldId();
        Arguments arguments = new Arguments();
        if (name != null) {
            arguments.add(String.class, ExpressionDef.constant(name));
        }
        String verb = switch (type) {
            case Physical physical -> {
                arguments.add(PhysicalType.class, PHYSICAL_TYPE.getStaticField(physical.type().name(), PHYSICAL_TYPE));
                yield PRIMITIVE_METHOD;
            }
            case Logical logical -> {
                arguments.add(LogicalType.class, logicalType(logical.type()));
                yield PRIMITIVE_METHOD;
            }
            case FileReference ignored -> "file";
            case Struct ignored -> "struct";
            case ListOf ignored -> "list";
            case VectorOf ignored -> "finiteVector";
            case MapOf ignored -> "map";
        };
        // A map key is always required
        if (owner != FileSchema.KeyBuilder.class) {
            arguments.add(RepetitionType.class, repetition(slot));
        }
        if (type instanceof VectorOf vector) {
            arguments.add(int.class, ExpressionDef.constant(vector.dimensions()));
        }
        // A struct sets its id among its fields, every other type in a lambda of its own
        if (fieldId != null && !(type instanceof Struct)) {
            Class<?> attributes = switch (type) {
                case Physical ignored -> FileSchema.PrimitiveBuilder.class;
                case Logical ignored -> FileSchema.AnnotatedPrimitiveBuilder.class;
                default -> FileSchema.GroupBuilder.class;
            };
            arguments.add(Consumer.class, lambda(attributes, "a" + depth, builder -> fieldId(builder, attributes, fieldId)));
        }
        switch (type) {
            case Struct struct -> arguments.add(Consumer.class, lambda(FileSchema.StructBuilder.class, "s" + depth, builder -> {
                ExpressionDef chain = fieldId == null ? builder : fieldId(builder, FileSchema.StructBuilder.class, fieldId);
                for (Column column : struct.columns()) {
                    chain = declare(chain, FileSchema.StructBuilder.class, column.name(), column.slot(), depth + 1);
                }
                return chain;
            }));
            case ListOf list -> arguments.add(Consumer.class, element(list.element(), "e" + depth, depth));
            case VectorOf vector -> arguments.add(Consumer.class, lambda(FileSchema.VectorElementBuilder.class, "e" + depth,
                builder -> vectorElement(builder, vector, depth)));
            case MapOf map -> {
                arguments.add(Consumer.class, lambda(FileSchema.KeyBuilder.class, "k" + depth,
                    builder -> declare(builder, FileSchema.KeyBuilder.class, null, map.key(), depth + 1)));
                arguments.add(Consumer.class, element(map.value(), "v" + depth, depth));
            }
            default -> {
                // a leaf takes no lambda
            }
        }
        return target.invoke(method(owner, verb, arguments.types()), arguments.values);
    }

    private ExpressionDef element(Slot slot, String parameter, int depth) {
        return lambda(FileSchema.ElementBuilder.class, parameter,
            builder -> declare(builder, FileSchema.ElementBuilder.class, null, slot, depth + 1));
    }

    private ExpressionDef vectorElement(ExpressionDef builder, VectorOf vector, int depth) {
        Arguments arguments = new Arguments();
        Class<?> attributesType;
        if (vector.element().type() instanceof Physical physical) {
            arguments.add(PhysicalType.class, PHYSICAL_TYPE.getStaticField(physical.type().name(), PHYSICAL_TYPE));
            attributesType = FileSchema.PrimitiveBuilder.class;
        } else {
            arguments.add(LogicalType.class, logicalType(((Logical) vector.element().type()).type()));
            attributesType = FileSchema.AnnotatedPrimitiveBuilder.class;
        }
        Integer elementId = vector.element().fieldId();
        if (elementId != null) {
            arguments.add(Consumer.class, lambda(attributesType, "a" + (depth + 1),
                attributes -> fieldId(attributes, attributesType, elementId)));
        }
        return builder.invoke(method(FileSchema.VectorElementBuilder.class, PRIMITIVE_METHOD, arguments.types()), arguments.values);
    }

    private static ExpressionDef fieldId(ExpressionDef builder, Class<?> builderType, int fieldId) {
        return builder.invoke(method(builderType, "fieldId", int.class), ExpressionDef.constant(fieldId));
    }

    private ExpressionDef lambda(Class<?> builderType, String parameter, Function<ExpressionDef, ExpressionDef> body) {
        LambdaDef lambda = TypeDef.parameterized(consumer, TypeDef.of(builderType))
            .getLambda(Map.of("T", TypeDef.of(builderType)));
        MethodDef target = lambda.getImplementation();
        // LambdaDef has a method for named parameters, but not in the SourceGen of all supported compilers
        MethodDef implementation = MethodDef.builder(target.getName())
            .addModifiers(target.getModifiers())
            .returns(target.getReturnType())
            .overrides()
            .addParameter(parameter, target.getParameters().getFirst().getType())
            .build((self, parameters) -> {
                ExpressionDef declaration = body.apply(parameters.getFirst());
                // The Kotlin generator of SourceGen 2.2 cannot write a lambda with a block body, nor can the older
                // Java generator that Python comes with, and the bytecode generator cannot write a lambda whose
                // expression body returns a value to a void method
                return switch (language) {
                    case KOTLIN, PYTHON -> declaration.returning();
                    default -> (StatementDef) declaration;
                };
            });
        return new ExpressionDef.Lambda(lambda.getType(), lambda.getMethod(), implementation);
    }

    private static ExpressionDef logicalType(LogicalType type) {
        return switch (type) {
            case LogicalType.StringType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "string"));
            case LogicalType.EnumType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "enumType"));
            case LogicalType.UuidType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "uuid"));
            case LogicalType.DateType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "date"));
            case LogicalType.JsonType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "json"));
            case LogicalType.BsonType ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "bson"));
            case LogicalType.Float16Type ignored -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "float16"));
            case LogicalType.GeometryType geometry -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "geometry", String.class),
                ExpressionDef.constant(geometry.crs()));
            case LogicalType.GeographyType geography -> LOGICAL_TYPE.invokeStatic(
                method(LogicalType.class, "geography", String.class, LogicalType.EdgeInterpolationAlgorithm.class),
                ExpressionDef.constant(geography.crs()),
                EDGE_INTERPOLATION.getStaticField(geography.edgeInterpolation().name(), EDGE_INTERPOLATION));
            case LogicalType.DecimalType decimal -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "decimal", int.class, int.class),
                ExpressionDef.constant(decimal.precision()), ExpressionDef.constant(decimal.scale()));
            case LogicalType.IntType intType -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "intType", int.class, boolean.class),
                ExpressionDef.constant(intType.bitWidth()), ExpressionDef.constant(intType.isSigned()));
            case LogicalType.TimeType time -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "time", boolean.class, LogicalType.TimeUnit.class),
                ExpressionDef.constant(time.isAdjustedToUTC()), timeUnit(time.unit()));
            case LogicalType.TimestampType timestamp -> LOGICAL_TYPE.invokeStatic(method(LogicalType.class, "timestamp", boolean.class, LogicalType.TimeUnit.class),
                ExpressionDef.constant(timestamp.isAdjustedToUTC()), timeUnit(timestamp.unit()));
            default -> throw new IllegalStateException("No declaration for the logical type " + type);
        };
    }

    private static ExpressionDef timeUnit(LogicalType.TimeUnit unit) {
        return TIME_UNIT.getStaticField(unit.name(), TIME_UNIT);
    }

    private static ExpressionDef repetition(Slot slot) {
        RepetitionType repetition = slot.optional() ? RepetitionType.OPTIONAL : RepetitionType.REQUIRED;
        return REPETITION.getStaticField(repetition.name(), REPETITION);
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {
        try {
            return owner.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("The Hardwood version on the processor classpath has no method " + owner.getName() + "." + name, e);
        }
    }

    /**
     * The arguments of a builder call with the parameter types that select the overload.
     */
    private static final class Arguments {
        private final List<Class<?>> parameterTypes = new ArrayList<>(5);
        private final List<ExpressionDef> values = new ArrayList<>(5);

        void add(Class<?> parameterType, ExpressionDef value) {
            parameterTypes.add(parameterType);
            values.add(value);
        }

        Class<?>[] types() {
            return parameterTypes.toArray(Class<?>[]::new);
        }
    }
}
