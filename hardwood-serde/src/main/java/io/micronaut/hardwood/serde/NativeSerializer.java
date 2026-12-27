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
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.FormattedSerializer;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.WrappedEncoder;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Writes a value as the Parquet type of its column, where Micronaut Serialization would write text.
 *
 * <p>The column is the same for every {@code @JsonFormat}. A serializer that does not say that it handles
 * formats is replaced for some of them, so this one does, and ignores them.</p>
 *
 * @param builtIn The serializer it replaces, which still writes a value that is not for a column, such as
 *                the key of a map before it is turned into text
 * @param writer  Writes the value to a column
 * @param <T>     The type of the value
 */
@Internal
record NativeSerializer<T>(Serializer<T> builtIn, Writer<T> writer) implements FormattedSerializer<T> {

    static final Map<Class<?>, Writer<?>> WRITERS = Map.of(
        LocalDate.class, (Writer<LocalDate>) ParquetEncoder::encodeDate,
        LocalTime.class, (Writer<LocalTime>) ParquetEncoder::encodeTime,
        LocalDateTime.class, (Writer<LocalDateTime>) ParquetEncoder::encodeLocalDateTime,
        Instant.class, (Writer<Instant>) ParquetEncoder::encodeInstant,
        OffsetDateTime.class, (Writer<OffsetDateTime>) (encoder, value) -> encoder.encodeInstant(value.toInstant()),
        ZonedDateTime.class, (Writer<ZonedDateTime>) (encoder, value) -> encoder.encodeInstant(value.toInstant()),
        UUID.class, (Writer<UUID>) ParquetEncoder::encodeUuid,
        JsonNode.class, (Writer<JsonNode>) ParquetEncoder::encodeDocument
    );

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends T> type, T value) throws IOException {
        if (WrappedEncoder.unwrap(encoder) instanceof ParquetEncoder parquetEncoder
            // A tree can also be written to a column of another type that has its shape
            && (!(value instanceof JsonNode) || parquetEncoder.isAtDocument())) {
            writer.write(parquetEncoder, value);
        } else {
            builtIn.serialize(encoder, context, type, value);
        }
    }

    /**
     * Writes a value to a column.
     *
     * @param <T> The type of the value
     */
    @FunctionalInterface
    interface Writer<T> {
        void write(ParquetEncoder encoder, T value) throws IOException;
    }
}
