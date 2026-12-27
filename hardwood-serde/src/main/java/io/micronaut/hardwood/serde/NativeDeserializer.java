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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.FormattedDeserializer;
import io.micronaut.serde.WrappedDecoder;
import io.micronaut.serde.exceptions.SerdeException;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Reads a value of the Parquet type that {@link NativeSerializer} writes. Text is still parsed, because
 * many writers store a UUID or a date as text.
 *
 * <p>Like {@link NativeSerializer} it says that it handles formats, or it would be replaced for some of them.</p>
 *
 * @param builtIn The deserializer it replaces
 * @param reader  Reads the value from a column
 * @param <T>     The type of the value
 */
@Internal
record NativeDeserializer<T>(Deserializer<T> builtIn, Reader<T> reader) implements FormattedDeserializer<T> {

    static final Map<Class<?>, Reader<?>> READERS = Map.of(
        LocalDate.class, (Reader<LocalDate>) ParquetDecoder::decodeDate,
        LocalTime.class, (Reader<LocalTime>) ParquetDecoder::decodeTime,
        LocalDateTime.class, (Reader<LocalDateTime>) ParquetDecoder::decodeLocalDateTime,
        Instant.class, (Reader<Instant>) ParquetDecoder::decodeInstant,
        OffsetDateTime.class, (Reader<OffsetDateTime>) decoder -> decoder.decodeInstant().atOffset(ZoneOffset.UTC),
        ZonedDateTime.class, (Reader<ZonedDateTime>) decoder -> decoder.decodeInstant().atZone(ZoneOffset.UTC),
        UUID.class, (Reader<UUID>) ParquetDecoder::decodeUuid
    );

    @Override
    public Deserializer<T> createSpecific(DecoderContext context, Argument<? super T> type) throws SerdeException {
        // For the format of a value that is stored as text
        Deserializer<T> specific = builtIn.createSpecific(context, type);
        return specific == builtIn ? this : new NativeDeserializer<>(specific, reader);
    }

    @Override
    public T deserialize(Decoder decoder, DecoderContext context, Argument<? super T> type) throws IOException {
        if (WrappedDecoder.unwrap(decoder) instanceof ParquetDecoder parquetDecoder
            && !(parquetDecoder.column() instanceof ColumnNode.Leaf leaf && leaf.isText())) {
            return reader.read(parquetDecoder);
        }
        return builtIn.deserialize(decoder, context, type);
    }

    /**
     * Reads a value from a column.
     *
     * @param <T> The type of the value
     */
    @FunctionalInterface
    interface Reader<T> {
        T read(ParquetDecoder decoder) throws IOException;
    }
}
