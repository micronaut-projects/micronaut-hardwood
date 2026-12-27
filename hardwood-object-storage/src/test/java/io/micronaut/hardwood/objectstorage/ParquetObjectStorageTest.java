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

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.NoSuchBeanException;
import io.micronaut.hardwood.serde.ParquetMapper;
import io.micronaut.hardwood.serde.ParquetRecordReader;
import io.micronaut.hardwood.serde.ParquetRecordWriter;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.objectstorage.ObjectStorageOperations;
import io.micronaut.objectstorage.range.ContentRange;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParquetObjectStorageTest {

    @Test
    void hasABeanWithTheNameOfTheBucket() throws IOException {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.object-storage.local.reports.enabled", true))) {
            ParquetMapper parquet = context.getBean(ParquetMapper.class);
            ParquetObjectStorage reports = context.getBean(ParquetObjectStorage.class, Qualifiers.byName("reports"));
            Measurement measurement = new Measurement(1, 1.5, 2.5, 3.5);
            try (ParquetRecordWriter<Measurement> writer = parquet.writer(reports.outputFile("a/b.parquet"), Measurement.class)) {
                writer.write(measurement);
            }

            assertEquals("reports:a/b.parquet", reports.inputFile("a/b.parquet").name());
            assertEquals(List.of(measurement), read(parquet, reports, Measurement.class));
            assertTrue(context.getBean(ObjectStorageOperations.class, Qualifiers.byName("reports")).exists("a/b.parquet"));
        }
    }

    @Test
    void hasABeanForEachBucket() {
        try (ApplicationContext context = ApplicationContext.run(Map.of("spec.name", "ParquetObjectStorageTest"))) {
            assertEquals(2, context.getBeansOfType(ParquetObjectStorage.class).size());
            context.getBean(MemoryStorage.class, Qualifiers.byName("archive")).put("a.parquet", new byte[] {1});
            assertDoesNotThrow(() -> context.getBean(ParquetObjectStorage.class, Qualifiers.byName("archive")).inputFile("a.parquet").open());
            NoSuchFileException e = assertThrows(NoSuchFileException.class,
                () -> context.getBean(ParquetObjectStorage.class, Qualifiers.byName("reports")).inputFile("a.parquet").open());
            assertEquals("reports:a.parquet", e.getFile());
        }
    }

    @Test
    void hasNoBeanWithoutABucket() {
        try (ApplicationContext context = ApplicationContext.run()) {
            assertThrows(NoSuchBeanException.class, () -> context.getBean(ParquetObjectStorage.class));
        }
    }

    @Test
    void readsOnlyTheColumnsOfTheType() throws IOException {
        MemoryStorage storage = new MemoryStorage();
        ParquetObjectStorage files = new ParquetObjectStorage(storage, "reports");
        ParquetMapper parquet = ParquetMapper.getDefault();
        Random random = new Random(1);
        List<Measurement> measurements = LongStream.range(0, 100_000)
            .mapToObj(id -> new Measurement(id, random.nextDouble(), random.nextDouble(), random.nextDouble()))
            .toList();
        try (ParquetRecordWriter<Measurement> writer = parquet.writer(files.outputFile("a/b.parquet"), Measurement.class)) {
            writer.writeAll(measurements);
        }

        List<Measurement.First> expected = measurements.stream().map(m -> new Measurement.First(m.id(), m.first())).toList();
        assertEquals(expected, read(parquet, files, Measurement.First.class));
        assertEquals(2, storage.ranges.size(), storage.ranges::toString);
        long size = storage.objects.get("a/b.parquet").length;
        long read = storage.ranges.stream().mapToLong(ContentRange::length).sum();
        assertTrue(read < size * 0.7, () -> read + " of " + size + " bytes: " + storage.ranges);
        assertEquals(0, storage.open.get());
    }

    @Factory
    @Requires(property = "spec.name", value = "ParquetObjectStorageTest")
    static class Buckets {

        @Singleton
        @Named("reports")
        MemoryStorage reports() {
            return new MemoryStorage();
        }

        @Singleton
        @Named("archive")
        MemoryStorage archive() {
            return new MemoryStorage();
        }
    }

    private static <T> List<T> read(ParquetMapper parquet, ParquetObjectStorage files, Class<T> type) throws IOException {
        try (ParquetRecordReader<T> reader = parquet.reader(files.inputFile("a/b.parquet"), type)) {
            return reader.stream().toList();
        }
    }
}
