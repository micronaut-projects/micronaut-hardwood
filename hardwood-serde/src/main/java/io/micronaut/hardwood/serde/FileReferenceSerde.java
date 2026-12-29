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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serde;
import io.micronaut.serde.exceptions.SerdeException;

import java.io.IOException;

/**
 * Refuses a file reference where there is no {@code FILE} column for it, such as inside a JSON document.
 */
@Internal
final class FileReferenceSerde implements Serde<PqFile> {

    static final FileReferenceSerde INSTANCE = new FileReferenceSerde();

    private FileReferenceSerde() {
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends PqFile> type, PqFile value) throws IOException {
        throw new SerdeException("Cannot write a file reference to [" + encoder.currentPath() + "], which is not a FILE column");
    }

    @Override
    public PqFile deserialize(Decoder decoder, DecoderContext context, Argument<? super PqFile> type) throws IOException {
        throw decoder.createDeserializationException("Cannot read a file reference from a value that is not in a FILE column", null);
    }
}
