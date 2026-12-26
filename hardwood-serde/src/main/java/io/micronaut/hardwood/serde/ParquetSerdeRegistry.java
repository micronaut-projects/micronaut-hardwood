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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.DefaultSerdeRegistry;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The serializers for Parquet. It is not a bean and does not register any, so the types it treats
 * differently are written as before in the other formats that an application uses.
 */
@Internal
final class ParquetSerdeRegistry extends DefaultSerdeRegistry {

    private final Map<Class<?>, NativeSerializer<?>> nativeSerializers;

    ParquetSerdeRegistry(BeanContext beanContext,
                         SerdeIntrospections introspections,
                         ConversionService conversionService,
                         SerdeConfiguration configuration,
                         SerializationConfiguration serializationConfiguration,
                         DeserializationConfiguration deserializationConfiguration) {
        super(beanContext, introspections, conversionService, new ParquetConfiguration.Values(configuration),
            new ParquetConfiguration.Writing(serializationConfiguration), deserializationConfiguration);
        nativeSerializers = new HashMap<>();
        NativeSerializer.WRITERS.forEach((type, writer) -> nativeSerializers.put(type, nativeSerializer(type, writer)));
    }

    @SuppressWarnings("unchecked")
    private <T> NativeSerializer<T> nativeSerializer(Class<T> type, NativeSerializer.Writer<?> writer) {
        Serializer<T> builtIn = Objects.requireNonNull(findInternalSerde(Argument.of(type)), () -> "No serializer for " + type);
        return new NativeSerializer<>(builtIn, (NativeSerializer.Writer<T>) writer);
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> Serializer<? super T> findSerializer(Argument<? extends T> type) throws SerdeException {
        Serializer<? super T> serializer = super.findSerializer(type);
        NativeSerializer<?> nativeSerializer = nativeSerializers.get(type.getType());
        // A serializer that the application declares for the type still applies
        if (nativeSerializer != null && nativeSerializer.builtIn() == serializer) {
            return (Serializer<? super T>) nativeSerializer;
        }
        return serializer;
    }
}
