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

import io.micronaut.context.BeanContext;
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
 * of {@code Box<Long>} is not the one of {@code Box<String>}. A schema that is declared for {@code Box<?>} is
 * used if there is none for the type arguments that are asked for.
 *
 * @param type        The type that is written
 * @param beanContext The context, to get the instances of beans that do not declare the type of their schema
 */
@Internal
@SuppressWarnings("rawtypes")
record SchemaOfTypeQualifier(Argument<?> type, BeanContext beanContext) implements Qualifier<ParquetSchemaDefinition> {

    @Override
    public <B extends BeanType<ParquetSchemaDefinition>> Stream<B> reduce(Class<ParquetSchemaDefinition> beanType, Stream<B> candidates) {
        List<Candidate<B>> sameClass = candidates.map(this::describe)
            .filter(candidate -> candidate.type().getType() == type.getType())
            .toList();
        List<Candidate<B>> selected = matching(sameClass, candidate -> isSame(candidate.type(), type, candidate.declared()));
        if (selected.isEmpty()) {
            selected = matching(sameClass, candidate -> isForAnyArguments(candidate.type()));
        }
        if (selected.isEmpty() && type.getTypeParameters().length == 0) {
            // Without type arguments any schema of the class will do, if there is only one
            selected = sameClass;
        }
        return selected.stream().map(Candidate::bean);
    }

    private static <B> List<Candidate<B>> matching(List<Candidate<B>> candidates, Predicate<Candidate<B>> predicate) {
        return candidates.stream().filter(predicate).toList();
    }

    @SuppressWarnings("unchecked")
    private <B extends BeanType<ParquetSchemaDefinition>> Candidate<B> describe(B bean) {
        BeanDefinition<ParquetSchemaDefinition> definition = (BeanDefinition<ParquetSchemaDefinition>) bean;
        List<Argument<?>> declared = definition.getTypeArguments(ParquetSchemaDefinition.class);
        // The bean of an instance that was registered with the context has no type arguments
        return declared.isEmpty()
            ? new Candidate<>(bean, beanContext.getBean(definition).type(), false)
            : new Candidate<>(bean, declared.getFirst(), true);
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
        return described.getTypeParameters().length > 0 && Stream.of(described.getTypeParameters()).allMatch(parameter -> parameter instanceof WildcardArgument<?> wildcard
            && !wildcard.hasLowerBound() && wildcard.getUpperBounds().stream().allMatch(bound -> bound.getType() == Object.class));
    }

    /**
     * A bean and the type of its schema.
     *
     * @param bean     The bean
     * @param type     The type of the schema
     * @param declared Whether the type was read from the declaration of the bean, and not from its instance
     * @param <B>      The type of the bean
     */
    private record Candidate<B>(B bean, Argument<?> type, boolean declared) {
    }
}
