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
import io.micronaut.core.annotation.Creator;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanMethod;
import io.micronaut.core.beans.BeanWriteProperty;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.annotation.AnnotationMetadataHierarchy;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.util.SerdePropertyAccess;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The names under which a type looks for its properties in a file. They come from the metadata of the type,
 * because its deserializer could only be asked by reading a record that does not exist.
 */
@Internal
final class PropertyNames {

    private static final String ANY_CASE = DeserializationConfiguration.Feature.ACCEPT_CASE_INSENSITIVE_PROPERTIES.name();
    private static final String SERIALIZATION_PACKAGE = "io.micronaut.serde.support.deserializers.";
    /**
     * What makes a type take columns that are not named after its properties.
     */
    private static final List<Class<? extends Annotation>> OTHER_NAMES = List.of(
        SerdeConfig.SerAnySetter.class,
        SerdeConfig.SerUnwrapped.class,
        SerdeConfig.SerSubtyped.class,
        SerdeConfig.SerValue.class
    );
    private static final List<String> OTHER_NAME_MEMBERS = List.of(
        SerdeConfig.WRAPPER_PROPERTY,
        SerdeConfig.TYPE_PROPERTY,
        SerdeConfig.RUNTIME_NAMING
    );

    private PropertyNames() {
    }

    /**
     * The names of the properties of a type, including the aliases. Ignored properties are among them,
     * because their columns are looked for as well and then skipped.
     *
     * @param introspections The introspections of the types that are read
     * @param type           The type
     * @param deserializer   The deserializer for the type
     * @return The names, or null if the type can look for other columns too
     */
    static @Nullable Set<String> of(SerdeIntrospections introspections, Argument<?> type, Deserializer<?> deserializer) {
        BeanIntrospection<?> introspection;
        try {
            introspection = introspections.getDeserializableIntrospection(type);
        } catch (IntrospectionException e) {
            return null;
        }
        if (hasOtherColumns(introspection, type, deserializer)) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (Argument<?> argument : introspection.getConstructorArguments()) {
            if (!add(names, introspection, argument.getName(), argument.getAnnotationMetadata())
                || !add(names, introspection, argument.getName(), metadata(introspection, argument))) {
                return null;
            }
        }
        for (BeanWriteProperty<?, ?> property : introspection.getBeanWriteProperties()) {
            if (!add(names, introspection, property.getName(), property.getAnnotationMetadata())) {
                return null;
            }
        }
        for (BeanMethod<?, ?> method : introspection.getBeanMethods()) {
            AnnotationMetadata metadata = method.getAnnotationMetadata();
            if (hasOtherNames(metadata)
                || metadata.isAnnotationPresent(SerdeConfig.SerSetter.class)
                && !add(names, introspection, NameUtils.getPropertyNameForSetter(method.getName()), metadata)) {
                return null;
            }
        }
        return names;
    }

    /**
     * The annotations of a constructor parameter, which has those of its property too.
     *
     * @param introspection The type that has it
     * @param argument      The parameter
     * @return The annotations
     */
    static AnnotationMetadata metadata(BeanIntrospection<?> introspection, Argument<?> argument) {
        return introspection.getProperty(argument.getName())
            .<AnnotationMetadata>map(property -> new AnnotationMetadataHierarchy(property.getAnnotationMetadata(), argument.getAnnotationMetadata()))
            .orElseGet(argument::getAnnotationMetadata);
    }

    /**
     * The name of a property or parameter.
     *
     * @param introspection The type that has it
     * @param name          Its name in the source
     * @param metadata      Its annotations
     * @return The name of its column
     */
    static String name(BeanIntrospection<?> introspection, String name, AnnotationMetadata metadata) {
        return metadata.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
            .or(() -> metadata.stringValue(SerdeConfig.class, SerdeConfig.NAMING)
                .or(() -> introspection.stringValue(SerdeConfig.class, SerdeConfig.NAMING))
                .flatMap(PropertyNamingStrategy::forName)
                .map(strategy -> strategy.translate(Argument.of(Object.class, name, metadata))))
            .orElse(name);
    }

    /**
     * Whether deserialization leaves out a property or parameter.
     *
     * @param metadata Its annotations
     * @return True if it does not look for a column
     */
    static boolean isIgnored(AnnotationMetadata metadata) {
        return metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED).orElse(false)
            || metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED_DESERIALIZATION).orElse(false)
            || !SerdePropertyAccess.canDeserialize(metadata);
    }

    private static boolean hasOtherColumns(BeanIntrospection<?> introspection, Argument<?> type, Deserializer<?> deserializer) {
        return !isOfSerialization(deserializer, introspection) || introspection.hasBuilder() && !introspection.getBeanType().isRecord()
            || hasOtherNames(introspection.getAnnotationMetadata()) || hasOtherNames(type.getAnnotationMetadata())
            || type.getAnnotationMetadata().isAnnotationPresent(SerdeConfig.SerIgnored.class)
            || isAnyCase(introspection.getAnnotationMetadata()) || isAnyCase(type.getAnnotationMetadata())
            || introspection.getConstructor().getAnnotationMetadata().stringValue(Creator.class, "mode").filter(SerdeConfig.SerCreatorMode.DELEGATING.name()::equals).isPresent();
    }

    private static boolean add(Set<String> names, BeanIntrospection<?> introspection, String name, AnnotationMetadata metadata) {
        if (hasOtherNames(metadata)) {
            return false;
        }
        names.add(name(introspection, name, metadata));
        names.addAll(List.of(metadata.stringValues(SerdeConfig.class, SerdeConfig.ALIASES)));
        return true;
    }

    private static boolean hasOtherNames(AnnotationMetadata metadata) {
        return OTHER_NAMES.stream().anyMatch(metadata::isAnnotationPresent)
            || OTHER_NAME_MEMBERS.stream().anyMatch(member -> metadata.isPresent(SerdeConfig.class, member));
    }

    private static boolean isAnyCase(AnnotationMetadata metadata) {
        return List.of(metadata.stringValues(SerdeConfig.class, SerdeConfig.FEATURES_WITH)).contains(ANY_CASE);
    }

    private static boolean isOfSerialization(Deserializer<?> deserializer, BeanIntrospection<?> introspection) {
        String name = deserializer.getClass().getName();
        return name.startsWith(SERIALIZATION_PACKAGE)
            || introspection.stringValue(SerdeConfig.class, SerdeConfig.SOURCEGEN_DESERIALIZER_CLASS).filter(name::equals).isPresent();
    }
}
