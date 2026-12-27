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
package io.micronaut.hardwood.objectstorage;

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.objectstorage.ObjectStorageOperations;
import io.micronaut.objectstorage.range.RangedObjectStorageOperations;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The Parquet files in a bucket of Micronaut Object Storage. There is a bean for each configured bucket, with its name.
 *
 * <p>The files can be used wherever Hardwood takes a file, such as with its readers and writers.</p>
 *
 * @since 1.0.0
 */
@EachBean(ObjectStorageOperations.class)
public class ParquetObjectStorage {

    private final ObjectStorageOperations<?, ?, ?> operations;
    private final @Nullable String name;

    /**
     * @param operations the operations of the bucket
     * @param name the name of the bucket in the configuration, which is only used in messages
     */
    public ParquetObjectStorage(@Parameter ObjectStorageOperations<?, ?, ?> operations, @Parameter @Nullable String name) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.name = name;
    }

    /**
     * A file to read. Only the parts of the object that a reader needs are requested, and all of them are of the object that
     * was there when the file was opened: reading fails if it is replaced meanwhile.
     *
     * <p>That needs the ETag of the object. If the storage has none for it, reading only fails if the size of the object is
     * another one. Do not replace such an object while it is read, because its new content would be mixed with the old.</p>
     *
     * @param key the key of the object
     * @return the file, which is not open yet
     * @throws UnsupportedOperationException if the storage cannot read a part of an object
     */
    public InputFile inputFile(String key) {
        Objects.requireNonNull(key, "key");
        if (operations instanceof RangedObjectStorageOperations<?> ranges) {
            return new ObjectStorageInputFile(ranges, key, describe(key));
        }
        throw new UnsupportedOperationException(operations.getClass().getName() + " cannot read a part of an object");
    }

    /**
     * A file to write. It is written to a temporary file, and uploaded when it is closed. Until then the bucket is not
     * changed, also if writing fails.
     *
     * @param key the key of the object, which is replaced if there is one
     * @return the file, which is not created yet
     */
    public OutputFile outputFile(String key) {
        Objects.requireNonNull(key, "key");
        return new ObjectStorageOutputFile(operations, key, describe(key));
    }

    private String describe(String key) {
        return name == null ? key : name + ":" + key;
    }
}
