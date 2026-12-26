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
import java.util.function.BiPredicate;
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
            ? sameClass.stream().filter(candidate -> isDescribed(candidate, described -> includes(described, type)))
            : sameType.stream();
    }

    private static boolean isDescribed(BeanType<ParquetSchemaDefinition> candidate, Predicate<Argument<?>> described) {
        return candidate instanceof BeanDefinition<ParquetSchemaDefinition> definition
            && definition.getTypeArguments(ParquetSchemaDefinition.class).stream().limit(1).anyMatch(described);
    }

    /**
     * Compares by position, because {@link Argument#equalsType(Argument)} also compares the names of the
     * type parameters, which an argument that is created by hand does not have.
     */
    private static boolean isSame(Argument<?> described, Argument<?> requested) {
        return described.getType() == requested.getType() && allParameters(described, requested, SchemaOfTypeQualifier::isSame);
    }

    private static boolean includes(Argument<?> described, Argument<?> requested) {
        return described.getTypeParameters().length == 0
            || allParameters(described, requested, (parameter, argument) -> isOpen(parameter)
                ? parameter.getType().isAssignableFrom(argument.getType())
                : isSame(parameter, argument));
    }

    private static boolean allParameters(Argument<?> described, Argument<?> requested, BiPredicate<Argument<?>, Argument<?>> condition) {
        Argument<?>[] parameters = described.getTypeParameters();
        Argument<?>[] arguments = requested.getTypeParameters();
        return parameters.length == arguments.length
            && IntStream.range(0, parameters.length).allMatch(i -> condition.test(parameters[i], arguments[i]));
    }

    private static boolean isOpen(Argument<?> parameter) {
        return parameter.isTypeVariable() && !(parameter instanceof WildcardArgument<?> wildcard && wildcard.hasLowerBound());
    }
}
