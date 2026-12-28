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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.hardwood.processor.ColumnType.Column;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.beans.visitor.IntrospectedTypeElementVisitor;
import io.micronaut.inject.processing.ProcessingException;
import io.micronaut.inject.visitor.TypeElementVisitor;
import io.micronaut.inject.visitor.VisitorContext;
import io.micronaut.inject.writer.GeneratedFile;
import io.micronaut.sourcegen.generator.SourceGenerator;
import io.micronaut.sourcegen.generator.SourceGenerators;
import io.micronaut.sourcegen.model.ClassDef;
import io.micronaut.sourcegen.model.ObjectDef;

import java.io.IOException;
import java.io.StringWriter;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Generates a {@link io.micronaut.hardwood.ParquetSchemaDefinition} for every type annotated with
 * {@link ParquetSchema}.
 */
@Internal
public final class ParquetSchemaVisitor implements TypeElementVisitor<ParquetSchema, Object> {

    private final Set<String> generated = new HashSet<>();

    @Override
    public Set<String> getSupportedAnnotationNames() {
        return Set.of(ParquetSchema.class.getName());
    }

    @Override
    public VisitorKind getVisitorKind() {
        return VisitorKind.ISOLATING;
    }

    /**
     * Visitors run from the highest order to the lowest. This one reads the property names that
     * Micronaut Serialization's {@code SerdeAnnotationVisitor} resolves, so it runs after it.
     */
    @Override
    public int getOrder() {
        return IntrospectedTypeElementVisitor.POSITION + 50;
    }

    @Override
    public void visitClass(ClassElement element, VisitorContext context) {
        if (!element.hasDeclaredAnnotation(ParquetSchema.class) || !generated.add(element.getName())) {
            return;
        }
        if (isPrivateOrEnclosedInPrivate(element)) {
            throw failure(element, "the type or an enclosing type is private");
        }
        if (!element.getDeclaredGenericPlaceholders().isEmpty()) {
            throw failure(element, "the type is generic, so its columns depend on the type arguments. Declare a ParquetSchemaDefinition bean for each type that is written");
        }
        if (SerdeShape.isEnum(element)) {
            throw failure(element, "an enum is written as a single value, so it has no columns");
        }
        if (element.isInterface() || element.isAbstract()) {
            throw failure(element, "the type is abstract or an interface");
        }
        if (element.isInner() && !element.isStatic()) {
            throw failure(element, "the type is a non-static inner class");
        }
        VisitorContext.Language language = context.getLanguage();
        SourceGenerator generator = SourceGenerators.findByLanguage(language).orElseThrow(() -> failure(element,
            "no Micronaut SourceGen generator for " + language
                + " is on the processor classpath" + (language == VisitorContext.Language.KOTLIN
                ? ". Add io.micronaut.sourcegen:micronaut-sourcegen-generator-kotlin to the ksp configuration" : "")));
        String schemaName = element.stringValue(ParquetSchema.class)
            .filter(StringUtils::isNotEmpty)
            .orElseGet(() -> defaultSchemaName(element));
        // The Kotlin generator of SourceGen 2.2 cannot write a lambda with a block body, and the bytecode
        // generator cannot write a lambda whose expression body returns a value to a void method
        ParquetSchemaSourceGen sourceGen = new ParquetSchemaSourceGen(language == VisitorContext.Language.KOTLIN);
        try {
            List<Column> columns = new ColumnResolver(element).resolve();
            ClassDef definition = sourceGen.generate(element, schemaName, columns);
            switch (language) {
                case GROOVY -> writeSource(generator, definition.markAsGenerated(), element, context, UnaryOperator.identity());
                case KOTLIN -> writeSource(generator, definition.markAsGenerated(), element, context,
                    source -> KotlinConstants.declare(source, columns));
                default -> generator.write(definition, context, element);
            }
        } catch (ProcessingException e) {
            throw e;
        } catch (Exception e) {
            generated.remove(element.getName());
            SourceGenerators.handleFatalException(element, ParquetSchema.class, e, postponed -> {
                throw postponed;
            });
        }
    }

    /**
     * Write a source that the generator does not write as needed. It leaves the class out without an error if
     * the compiler does not accept a source, as Groovy does before Micronaut 5.3, and it has no way to declare
     * a constant of Kotlin, without which the column names cannot be used in annotations.
     */
    private static void writeSource(SourceGenerator generator, ObjectDef definition, ClassElement element, VisitorContext context,
                                    UnaryOperator<String> completion) throws IOException {
        GeneratedFile generatedFile = context.visitGeneratedSourceFile(definition.getPackageName(), definition.getSimpleName(), element)
            .orElseThrow(() -> failure(element, generator.getLanguage() == VisitorContext.Language.GROOVY
                ? "Groovy needs Micronaut 5.3 or later to compile generated classes"
                : "the compiler does not accept the " + generator.getLanguage() + " source of " + definition.getName()));
        generatedFile.write(writer -> {
            StringWriter source = new StringWriter();
            generator.write(definition, source);
            writer.write(completion.apply(source.toString()));
        });
    }

    private static boolean isPrivateOrEnclosedInPrivate(ClassElement element) {
        ClassElement current = element;
        while (current != null) {
            if (current.isPrivate()) {
                return true;
            }
            current = current.getEnclosingType().orElse(null);
        }
        return false;
    }

    private static ProcessingException failure(ClassElement element, String reason) {
        return new ProcessingException(element, "Cannot generate the Parquet schema of [" + element.getName() + "]: " + reason);
    }

    private static String defaultSchemaName(ClassElement element) {
        String simpleName = element.getSimpleName();
        return Objects.requireNonNull(NameUtils.decapitalize(simpleName.substring(simpleName.lastIndexOf('$') + 1)));
    }
}
