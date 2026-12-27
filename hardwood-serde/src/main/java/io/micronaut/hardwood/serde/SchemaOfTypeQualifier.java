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

import io.micronaut.context.Qualifier;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.WildcardArgument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Finds the schema of exactly one type. The schema of a supertype does not have all columns, and the one
 * of {@code Box<Long>} is not the one of {@code Box<String>}. A schema that is declared for {@code Box<?>} is
 * used if there is none for the type arguments that are asked for.
 *
 * @param type The type that is written
 */
@Internal
@SuppressWarnings("rawtypes")
record SchemaOfTypeQualifier(Argument<?> type) implements Qualifier<ParquetSchemaDefinition> {

    @Override
    public <B extends BeanType<ParquetSchemaDefinition>> Stream<B> reduce(Class<ParquetSchemaDefinition> beanType, Stream<B> candidates) {
        List<B> sameClass = matching(candidates.toList(), described -> described.getType() == type.getType());
        List<B> sameType = matching(sameClass, described -> isSame(described, type, true));
        if (!sameType.isEmpty()) {
            return sameType.stream();
        }
        List<B> forAnyArguments = matching(sameClass, SchemaOfTypeQualifier::isForAnyArguments);
        // Without type arguments any schema of the class will do, if there is only one
        return forAnyArguments.isEmpty() && type.getTypeParameters().length == 0 ? sameClass.stream() : forAnyArguments.stream();
    }

    /**
     * Match programmatically registered {@link ParquetSchemaDefinition} instances using {@link ParquetSchemaDefinition#type()}.
     *
     * @param candidates The candidate instances
     * @param requested  The requested argument
     * @return The unique matching definition, or null if none match
     */
    static @Nullable ParquetSchemaDefinition<?> matchInstance(List<ParquetSchemaDefinition> candidates, Argument<?> requested) {
        List<ParquetSchemaDefinition> sameClass = candidates.stream()
            .filter(candidate -> candidate.type().getType() == requested.getType())
            .toList();
        List<ParquetSchemaDefinition> sameType = sameClass.stream()
            .filter(candidate -> isSame(candidate.type(), requested, false))
            .toList();
        if (sameType.size() == 1) {
            return sameType.getFirst();
        }
        if (!sameType.isEmpty()) {
            return null;
        }
        List<ParquetSchemaDefinition> forAnyArguments = sameClass.stream()
            .filter(candidate -> isForAnyArguments(candidate.type()))
            .toList();
        if (forAnyArguments.size() == 1) {
            return forAnyArguments.getFirst();
        }
        return forAnyArguments.isEmpty() && requested.getTypeParameters().length == 0 && sameClass.size() == 1
            ? sameClass.getFirst()
            : null;
    }

    private static <B extends BeanType<ParquetSchemaDefinition>> List<B> matching(List<B> candidates, Predicate<Argument<?>> described) {
        return candidates.stream().filter(candidate -> isDescribed(candidate, described)).toList();
    }

    private static boolean isDescribed(BeanType<ParquetSchemaDefinition> candidate, Predicate<Argument<?>> described) {
        return candidate instanceof BeanDefinition<ParquetSchemaDefinition> definition
            && definition.getTypeArguments(ParquetSchemaDefinition.class).stream().limit(1).anyMatch(described);
    }

    /**
     * {@link Argument#equalsType(Argument)} does not do, because it also compares the names of the type
     * parameters, which an argument that is created by hand does not have, and ignores wildcards.
     *
     * @param described The type of a schema
     * @param requested The type that is asked for
     * @param declared  Whether the type of the schema was read from the declaration of a bean, which can have
     *                  open type variables. In {@code Argument.of(Box.class, String.class)} String is one too
     */
    private static boolean isSame(Argument<?> described, Argument<?> requested, boolean declared) {
        if (described instanceof WildcardArgument<?> wildcard) {
            return requested instanceof WildcardArgument<?> other
                && areSame(wildcard.getUpperBounds(), other.getUpperBounds(), declared)
                && areSame(wildcard.getLowerBounds(), other.getLowerBounds(), declared);
        }
        return !(declared && described.isTypeVariable())
            && !(requested instanceof WildcardArgument<?>)
            && described.getType() == requested.getType()
            && areSame(List.of(described.getTypeParameters()), List.of(requested.getTypeParameters()), declared);
    }

    private static boolean areSame(List<Argument<?>> described, List<Argument<?>> requested, boolean declared) {
        return described.size() == requested.size()
            && IntStream.range(0, described.size()).allMatch(i -> isSame(described.get(i), requested.get(i), declared));
    }

    /**
     * Whether a type is declared as {@code Box<?>}. {@code Box} and the {@code Box<T>} of a generic bean look
     * the same here, and what is known of {@code T} does not tell which type arguments it allows.
     */
    private static boolean isForAnyArguments(Argument<?> described) {
        return Stream.of(described.getTypeParameters()).allMatch(parameter -> parameter instanceof WildcardArgument<?> wildcard
            && !wildcard.hasLowerBound() && wildcard.getUpperBounds().stream().allMatch(bound -> bound.getType() == Object.class));
    }
}
