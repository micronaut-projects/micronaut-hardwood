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

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Finds the schema of exactly one type. The schema of a supertype does not have all columns, and the one
 * of {@code Box<Long>} is not the one of {@code Box<String>}. A schema that is declared for {@code Box} or
 * {@code Box<?>} is used if there is none for the type arguments that are asked for.
 *
 * @param type The type that is written
 */
@Internal
@SuppressWarnings("rawtypes")
record SchemaOfTypeQualifier(Argument<?> type) implements Qualifier<ParquetSchemaDefinition> {

    @Override
    public <B extends BeanType<ParquetSchemaDefinition>> Stream<B> reduce(Class<ParquetSchemaDefinition> beanType, Stream<B> candidates) {
        List<B> sameClass = candidates.filter(candidate -> isDescribed(candidate, described -> described.getType() == type.getType())).toList();
        if (type.getTypeParameters().length == 0) {
            return sameClass.stream();
        }
        List<B> sameType = sameClass.stream().filter(candidate -> isDescribed(candidate, described -> isSame(described, type))).toList();
        return sameType.isEmpty()
            ? sameClass.stream().filter(candidate -> isDescribed(candidate, described -> isForAnyArguments(described, type)))
            : sameType.stream();
    }

    private static boolean isDescribed(BeanType<ParquetSchemaDefinition> candidate, Predicate<Argument<?>> described) {
        return candidate instanceof BeanDefinition<ParquetSchemaDefinition> definition
            && definition.getTypeArguments(ParquetSchemaDefinition.class).stream().limit(1).anyMatch(described);
    }

    /**
     * {@link Argument#equalsType(Argument)} does not do, because it also compares the names of the type
     * parameters, which an argument that is created by hand does not have, and ignores wildcards.
     */
    private static boolean isSame(Argument<?> first, Argument<?> second) {
        if (first instanceof WildcardArgument<?> wildcard && second instanceof WildcardArgument<?> other) {
            return areSame(wildcard.getUpperBounds(), other.getUpperBounds()) && areSame(wildcard.getLowerBounds(), other.getLowerBounds());
        }
        return !(first instanceof WildcardArgument<?>) && !(second instanceof WildcardArgument<?>)
            && first.getType() == second.getType()
            && areSame(List.of(first.getTypeParameters()), List.of(second.getTypeParameters()));
    }

    private static boolean areSame(List<Argument<?>> first, List<Argument<?>> second) {
        return first.size() == second.size() && IntStream.range(0, first.size()).allMatch(i -> isSame(first.get(i), second.get(i)));
    }

    /**
     * Whether a type is declared without type arguments. The compiler gives it the type parameters of its
     * class then, with the types that they are bounded by.
     */
    private static boolean isForAnyArguments(Argument<?> described, Argument<?> requested) {
        Argument<?>[] parameters = described.getTypeParameters();
        Argument<?>[] arguments = requested.getTypeParameters();
        return parameters.length == 0 || parameters.length == arguments.length
            && IntStream.range(0, parameters.length).allMatch(i -> parameters[i] instanceof WildcardArgument<?> wildcard
                ? !wildcard.hasLowerBound() && wildcard.getUpperBounds().stream().allMatch(bound -> bound.getType() == Object.class)
                : parameters[i].isTypeVariable() && parameters[i].getType().isAssignableFrom(arguments[i].getType()));
    }
}
