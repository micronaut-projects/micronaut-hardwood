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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.Element;
import io.micronaut.inject.ast.ElementQuery;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.inject.ast.PropertyElementQuery;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.util.SerdePropertyAccess;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the Micronaut Serialization metadata of a type or property says about the shape of the output.
 *
 * <p>Several annotations make serialization write something other than one value per property. The schema
 * would then disagree with what is written, which only shows when a file is written. The {@code unsupported}
 * methods find these cases so that they fail the compilation.</p>
 */
@Internal
final class SerdeShape {

    private static final String DEFAULT_SERIALIZER = "io.micronaut.serde.Serializer";
    private static final List<String> NAMING_ANNOTATIONS = List.of(
        "com.fasterxml.jackson.annotation.JsonProperty",
        "com.fasterxml.jackson.annotation.JsonGetter"
    );
    private static final String UNWRAP_SINGLE_ELEMENTS = "WRITE_SINGLE_ELEM_ARRAYS_UNWRAPPED";

    private SerdeShape() {
    }

    /**
     * Whether a type is an enum. {@link ClassElement#isEnum()} is false for the argument of a type variable
     * that is inherited, such as the element of a {@code List<Kind>} seen as a collection.
     *
     * @param type The type
     * @return True if it is an enum
     */
    static boolean isEnum(ClassElement type) {
        return type.isEnum() || !type.isArray() && !type.getName().equals(Enum.class.getName()) && type.isAssignable(Enum.class);
    }

    /**
     * Whether serialization writes a property, going by the property alone.
     *
     * @param property  The property
     * @param valueType The type of its value
     * @return True if it is written
     */
    static boolean isWritten(PropertyElement property, ClassElement valueType) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        return !property.isWriteOnly()
            && !metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED).orElse(false)
            && !metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED_SERIALIZATION).orElse(false)
            && !valueType.hasAnnotation(SerdeConfig.SerIgnored.SerType.class)
            && SerdePropertyAccess.canSerialize(metadata);
    }

    /**
     * Whether a type selects a property. The serialization processor also marks the properties that the
     * type ignores, but only on the types it visits, and that can happen after this.
     *
     * <p>As in the serialization processor, a type refers to a property by its explicit name if it has one
     * and otherwise by its Java name, not by the name a naming strategy gives it.</p>
     *
     * @param type           The type that has the property
     * @param property       The property
     * @param translatedName The name the naming strategy gives the property
     * @return True if the type does not exclude it
     */
    static boolean isSelected(ClassElement type, PropertyElement property, String translatedName) {
        String name = property.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
            // The serialization processor also sets the name that comes from the naming strategy
            .filter(explicitName -> !explicitName.equals(translatedName)
                || NAMING_ANNOTATIONS.stream().anyMatch(annotation -> property.stringValue(annotation).filter(explicitName::equals).isPresent()))
            .orElseGet(property::getName);
        if (!type.booleanValue(SerdeConfig.SerIgnored.class, SerdeConfig.SerIgnored.ALLOW_SERIALIZE).orElse(false)
            && List.of(type.stringValues(SerdeConfig.SerIgnored.class)).contains(name)) {
            return false;
        }
        List<String> included = List.of(type.stringValues(SerdeConfig.SerIncluded.class));
        return included.isEmpty() || included.contains(name);
    }

    /**
     * Whether serialization can leave out a value that is not null, because of an inclusion rule or because
     * the property belongs to a view that is not active.
     *
     * @param type      The type that has the property
     * @param property  The property
     * @param valueType The type of its value
     * @return True if the value can be left out
     */
    static boolean canOmit(ClassElement type, PropertyElement property, ClassElement valueType) {
        if (property.isPresent(SerdeConfig.class, SerdeConfig.VIEWS) || type.isPresent(SerdeConfig.class, SerdeConfig.VIEWS)) {
            return true;
        }
        SerdeConfig.SerInclude include = property.enumValue(SerdeConfig.class, SerdeConfig.INCLUDE, SerdeConfig.SerInclude.class)
            .or(() -> type.enumValue(SerdeConfig.class, SerdeConfig.INCLUDE, SerdeConfig.SerInclude.class))
            .orElse(SerdeConfig.SerInclude.ALWAYS);
        return switch (include) {
            case NON_DEFAULT -> true;
            case NON_EMPTY -> valueType.isArray() || !valueType.isPrimitive();
            default -> false;
        };
    }

    /**
     * The member whose value serialization writes in place of an object ({@code @JsonValue}).
     *
     * @param type The type
     * @return The member, or null if the type has none
     */
    static @Nullable ValueMember valueMember(ClassElement type) {
        for (PropertyElement property : type.getBeanProperties(PropertyElementQuery.of(type))) {
            ClassElement valueType = property.getReadType().orElseGet(property::getGenericType);
            if (property.hasAnnotation(SerdeConfig.SerValue.class) && isWritten(property, valueType)) {
                return new ValueMember(property, valueType);
            }
        }
        // The getter of a property that is not written is not a value member either
        Set<String> getters = type.getBeanProperties(PropertyElementQuery.of(type)).stream()
            .flatMap(property -> property.getReadMethod().stream())
            .map(MethodElement::getName)
            .collect(Collectors.toSet());
        return type.getEnclosedElements(ElementQuery.ALL_METHODS.onlyInstance()).stream()
            .filter(method -> method.hasAnnotation(SerdeConfig.SerValue.class) && !method.hasParameters() && !getters.contains(method.getName()))
            .findFirst()
            .map(method -> new ValueMember(method, method.getGenericReturnType()))
            .orElse(null);
    }

    /**
     * Why the schema of a type cannot be derived from its properties.
     *
     * @param type The type
     * @return The reason, or null if it can
     */
    static @Nullable String unsupported(ClassElement type) {
        if (type.stringValue(SerdeConfig.class, SerdeConfig.WRAPPER_PROPERTY).isPresent()) {
            return "is written inside a wrapper object (@JsonRootName)";
        }
        if (isPolymorphic(type)) {
            return "is written with a type discriminator, because it or a supertype declares subtypes";
        }
        if (!type.getEnclosedElements(ElementQuery.ALL_METHODS.onlyInstance().annotated(m -> m.hasAnnotation(SerdeConfig.SerAnyGetter.class))).isEmpty()) {
            return "has dynamic properties (@JsonAnyGetter)";
        }
        FormatConfiguration format = FormatConfiguration.from(type.getAnnotationMetadata());
        if (format != null && format.shape() != FormatConfiguration.Shape.ANY && (isEnum(type) || !format.shape().isPojoShape())) {
            return "is written in the shape " + format.shape();
        }
        return unsupported(type.getAnnotationMetadata());
    }

    /**
     * Why the column of a property or value member cannot be derived from its type.
     *
     * @param metadata The metadata of the property or member
     * @param temporal Whether the value is a date or time, which has one representation in Parquet
     * @return The reason, or null if it can
     */
    static @Nullable String unsupported(AnnotationMetadata metadata, boolean temporal) {
        if (metadata.hasAnnotation(SerdeConfig.SerUnwrapped.class)) {
            return "is unwrapped into its parent (@JsonUnwrapped)";
        }
        if (metadata.hasAnnotation(SerdeConfig.SerAnyGetter.class)) {
            return "has dynamic properties (@JsonAnyGetter)";
        }
        if (metadata.hasAnnotation(SerdeConfig.SerSubtyped.class)) {
            return "is written with a type discriminator, because it declares subtypes";
        }
        if (metadata.hasAnnotation(SerdeConfig.SerManagedRef.class) || metadata.hasAnnotation(SerdeConfig.SerBackRef.class)
            || metadata.booleanValue(SerdeConfig.class, SerdeConfig.OBJECT_IDENTITY).orElse(false)
            || metadata.stringValue(SerdeConfig.class, SerdeConfig.ID_REFERENCE).isPresent()) {
            return "is written as a reference to another object";
        }
        if (metadata.stringValues(SerdeConfig.SerIgnored.class).length > 0 || metadata.stringValues(SerdeConfig.SerIncluded.class).length > 0) {
            return "selects properties of its type for this property only. Select them on the type";
        }
        if (Arrays.asList(metadata.stringValues(SerdeConfig.class, SerdeConfig.FEATURES_WITH)).contains(UNWRAP_SINGLE_ELEMENTS)) {
            return "is written without a list when it has a single element (" + UNWRAP_SINGLE_ELEMENTS + ")";
        }
        if (!temporal && FormatConfiguration.from(metadata) != null) {
            return "has a format (@JsonFormat), which only dates and times can have";
        }
        return unsupported(metadata);
    }

    private static @Nullable String unsupported(AnnotationMetadata metadata) {
        String serializer = metadata.stringValue(SerdeConfig.class, SerdeConfig.SERIALIZER_CLASS)
            .filter(name -> !name.equals(DEFAULT_SERIALIZER))
            .orElse(null);
        if (serializer != null) {
            return "is written by the custom serializer [" + serializer + "], whose output is not known at compile time";
        }
        String serializeAs = metadata.stringValue(SerdeConfig.class, SerdeConfig.SERIALIZE_AS).orElse(null);
        if (serializeAs != null) {
            return "is written as [" + serializeAs + "]. Use that type instead";
        }
        if (metadata.stringValue(SerdeConfig.class, SerdeConfig.FILTER).isPresent()) {
            return "is filtered at runtime (@JsonFilter)";
        }
        return null;
    }

    private static boolean isPolymorphic(ClassElement type) {
        return type.hasAnnotation(SerdeConfig.SerSubtyped.class)
            || type.getInterfaces().stream().anyMatch(SerdeShape::isPolymorphic)
            || type.getSuperType().filter(SerdeShape::isPolymorphic).isPresent();
    }

    /**
     * The member whose value stands for its object.
     *
     * @param element The property or method
     * @param type    The type of its value
     */
    record ValueMember(Element element, ClassElement type) {
    }
}
