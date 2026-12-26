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
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanType;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * Finds the schema of exactly one type. The schema of a supertype does not have all columns, and the one
 * of {@code Box<Long>} is not the one of {@code Box<String>}. A schema that is declared for {@code Box}
 * without a type argument is used if there is none for the type arguments that are asked for.
 *
 * @param type The type that is written
 */
@Internal
@SuppressWarnings("rawtypes")
record SchemaOfTypeQualifier(Argument<?> type) implements Qualifier<ParquetSchemaDefinition> {

    @Override
    public <B extends BeanType<ParquetSchemaDefinition>> Stream<B> reduce(Class<ParquetSchemaDefinition> beanType, Stream<B> candidates) {
        List<B> sameClass = candidates.filter(candidate -> {
            Argument<?> described = describedType(candidate);
            return described != null && described.getType() == type.getType();
        }).toList();
        if (type.getTypeParameters().length == 0) {
            return sameClass.stream();
        }
        List<B> sameType = sameClass.stream().filter(candidate -> type.equalsType(describedType(candidate))).toList();
        return sameType.isEmpty() ? sameClass.stream().filter(candidate -> isGeneric(describedType(candidate))) : sameType.stream();
    }

    private static @Nullable Argument<?> describedType(BeanType<ParquetSchemaDefinition> candidate) {
        if (candidate instanceof BeanDefinition<ParquetSchemaDefinition> definition) {
            List<Argument<?>> arguments = definition.getTypeArguments(ParquetSchemaDefinition.class);
            return arguments.isEmpty() ? null : arguments.getFirst();
        }
        return null;
    }

    private static boolean isGeneric(@Nullable Argument<?> described) {
        return described != null
            && Arrays.stream(described.getTypeParameters()).allMatch(argument -> argument.isTypeVariable() || argument.getType() == Object.class);
    }
}
