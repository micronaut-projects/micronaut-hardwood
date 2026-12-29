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

import dev.hardwood.row.PqFile;
import io.micronaut.context.BeanContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Serde;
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
 * The serializers and deserializers for Parquet. It is not a bean and does not register any, so the types
 * it treats differently are written and read as before in the other formats that an application uses.
 */
@Internal
final class ParquetSerdeRegistry extends DefaultSerdeRegistry {

    private static final NativeSerializer<PqFile> FILE_SERIALIZER = new NativeSerializer<>(FileReferenceSerde.INSTANCE, ParquetEncoder::encodeFile);
    private static final NativeDeserializer<PqFile> FILE_DESERIALIZER = new NativeDeserializer<>(FileReferenceSerde.INSTANCE, ParquetDecoder::decodeFile);

    private final SerdeIntrospections introspections;
    private final Documents documents;
    private final Map<Class<?>, NativeSerializer<?>> nativeSerializers = new HashMap<>();
    private final Map<Class<?>, NativeDeserializer<?>> nativeDeserializers = new HashMap<>();

    ParquetSerdeRegistry(BeanContext beanContext,
                         SerdeIntrospections introspections,
                         ConversionService conversionService,
                         SerdeConfiguration configuration,
                         SerializationConfiguration serializationConfiguration,
                         DeserializationConfiguration deserializationConfiguration) {
        super(beanContext, introspections, conversionService, new ParquetConfiguration.Values(configuration),
            new ParquetConfiguration.Writing(serializationConfiguration), new ParquetConfiguration.Reading(deserializationConfiguration));
        this.introspections = introspections;
        this.documents = new Documents(configuration, conversionService);
        NativeSerializer.WRITERS.forEach((type, writer) -> nativeSerializers.put(type, nativeSerializer(type, writer)));
        NativeDeserializer.READERS.forEach((type, reader) -> nativeDeserializers.put(type, nativeDeserializer(type, reader)));
    }

    @SuppressWarnings("unchecked")
    private <T> NativeSerializer<T> nativeSerializer(Class<T> type, NativeSerializer.Writer<?> writer) {
        return new NativeSerializer<>(builtIn(type), (NativeSerializer.Writer<T>) writer);
    }

    @SuppressWarnings("unchecked")
    private <T> NativeDeserializer<T> nativeDeserializer(Class<T> type, NativeDeserializer.Reader<?> reader) {
        return new NativeDeserializer<>(builtIn(type), (NativeDeserializer.Reader<T>) reader);
    }

    private <T> Serde<T> builtIn(Class<T> type) {
        return Objects.requireNonNull(findInternalSerde(Argument.of(type)), () -> "No serializer for " + type);
    }

    /**
     * @return The introspections of the types that can be read
     */
    SerdeIntrospections introspections() {
        return introspections;
    }

    /**
     * @return Converts the columns that hold documents
     */
    Documents documents() {
        return documents;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> Serializer<? super T> findSerializer(Argument<? extends T> type) throws SerdeException {
        if (type.getType() == PqFile.class) {
            return (Serializer<? super T>) FILE_SERIALIZER;
        }
        Serializer<? super T> serializer = super.findSerializer(type);
        NativeSerializer<?> nativeSerializer = nativeSerializers.get(type.getType());
        // A serializer that the application declares for the type still applies
        if (nativeSerializer != null && nativeSerializer.builtIn() == serializer) {
            return (Serializer<? super T>) nativeSerializer;
        }
        return serializer;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
        if (type.getType() == PqFile.class) {
            return (Deserializer<? extends T>) FILE_DESERIALIZER;
        }
        Deserializer<? extends T> deserializer = super.findDeserializer(type);
        NativeDeserializer<?> nativeDeserializer = nativeDeserializers.get(type.getType());
        if (nativeDeserializer != null && nativeDeserializer.builtIn() == deserializer) {
            return (Deserializer<? extends T>) nativeDeserializer;
        }
        return deserializer;
    }
}
