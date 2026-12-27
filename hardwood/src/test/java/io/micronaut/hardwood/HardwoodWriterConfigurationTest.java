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
package io.micronaut.hardwood;

import dev.hardwood.HardwoodContext;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.PrecisionLossPolicy;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.exceptions.ConfigurationException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HardwoodWriterConfigurationTest {

    @Test
    void theDefaultsAreThoseOfHardwood() {
        WriterConfig config = writerConfig(Map.of());

        assertEquals(WriterConfig.DEFAULT_COMPRESSION, config.compression());
        assertEquals(WriterConfig.DEFAULT_PAGE_TARGET_BYTES, config.pageTargetBytes());
        assertEquals(WriterConfig.DEFAULT_PAGE_TARGET_ROWS, config.pageTargetRows());
        assertEquals(WriterConfig.DEFAULT_ROW_GROUP_BUFFER_TARGET_BYTES, config.rowGroupBufferTargetBytes());
        assertEquals(WriterConfig.DEFAULT_ROW_GROUP_TARGET_ROWS, config.rowGroupTargetRows());
        assertEquals(WriterConfig.DEFAULT_PRECISION_LOSS_POLICY, config.precisionLossPolicy());
    }

    @Test
    void everySettingApplies() {
        WriterConfig config = writerConfig(Map.of(
            "micronaut.hardwood.writer.compression", "zstd",
            "micronaut.hardwood.writer.compression-level", "7",
            "micronaut.hardwood.writer.page-target-bytes", "64KB",
            "micronaut.hardwood.writer.page-target-rows", "100",
            "micronaut.hardwood.writer.row-group-buffer-target-bytes", "16MB",
            "micronaut.hardwood.writer.row-group-target-rows", "5000",
            "micronaut.hardwood.writer.precision-loss-policy", "truncate"
        ));

        assertEquals(Compression.zstd().level(7), config.compression());
        assertEquals(64 * 1024, config.pageTargetBytes());
        assertEquals(100, config.pageTargetRows());
        assertEquals(16L * 1024 * 1024, config.rowGroupBufferTargetBytes());
        assertEquals(5000, config.rowGroupTargetRows());
        assertEquals(PrecisionLossPolicy.TRUNCATE, config.precisionLossPolicy());
    }

    @Test
    void aCodecWithItsDefaultLevel() {
        assertEquals(Compression.snappy(), writerConfig(Map.of("micronaut.hardwood.writer.compression", "SNAPPY")).compression());
    }

    @Test
    void aLevelNeedsACodecThatHasLevels() {
        assertEquals("[micronaut.hardwood.writer.compression-level] needs [micronaut.hardwood.writer.compression] to be set too",
            assertThrows(ConfigurationException.class, () -> writerConfig(Map.of("micronaut.hardwood.writer.compression-level", "7"))).getMessage());
        assertEquals("[micronaut.hardwood.writer.compression-level] is set, but SNAPPY has no levels",
            assertThrows(ConfigurationException.class, () -> writerConfig(Map.of(
                "micronaut.hardwood.writer.compression", "SNAPPY",
                "micronaut.hardwood.writer.compression-level", "7"
            ))).getMessage());
    }

    @Test
    void everyFileHasItsOwnConfiguration() {
        try (ApplicationContext context = ApplicationContext.run()) {
            HardwoodWriterConfiguration configuration = context.getBean(HardwoodWriterConfiguration.class);

            assertNotSame(configuration.newBuilder(), configuration.newBuilder());
        }
    }

    @Test
    @SuppressWarnings("removal")
    void theNumberOfThreads() {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.hardwood.threads", "0"))) {
            // A context without threads has no executor
            assertThrows(UnsupportedOperationException.class, context.getBean(HardwoodContext.class)::executor);
        }
    }

    @Test
    void invalidCompressionLevelThrowsConfigurationException() {
        assertThrows(ConfigurationException.class, () -> writerConfig(Map.of(
            "micronaut.hardwood.writer.compression", "GZIP",
            "micronaut.hardwood.writer.compression-level", "99"
        )));
    }

    @Test
    void invalidSizesThrowConfigurationException() {
        assertThrows(ConfigurationException.class, () -> writerConfig(Map.of(
            "micronaut.hardwood.writer.page-target-bytes", "0"
        )));
        assertThrows(ConfigurationException.class, () -> writerConfig(Map.of(
            "micronaut.hardwood.writer.row-group-target-rows", "-1"
        )));
    }

    @Test
    void negativeThreadsThrowsConfigurationException() {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.hardwood.threads", "-1"))) {
            RuntimeException e = assertThrows(RuntimeException.class, () -> context.getBean(HardwoodContext.class));
            assertEquals(ConfigurationException.class, e.getCause() instanceof ConfigurationException ? e.getCause().getClass() : e.getClass());
        }
    }

    @Test
    void customHardwoodContextBeanReplacesDefault() {
        try (HardwoodContext custom = HardwoodContext.create(0);
             ApplicationContext context = ApplicationContext.builder().singletons(custom).start()) {
            assertEquals(custom, context.getBean(HardwoodContext.class));
        }
    }

    private static WriterConfig writerConfig(Map<String, Object> properties) {
        try (ApplicationContext context = ApplicationContext.run(properties)) {
            return context.getBean(HardwoodWriterConfiguration.class).newBuilder().build();
        }
    }
}
