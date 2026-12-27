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

import dev.hardwood.metadata.CompressionCodec;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.PrecisionLossPolicy;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.convert.format.ReadableBytes;
import org.jspecify.annotations.Nullable;

/**
 * The configuration of the files an application writes. Hardwood's defaults apply to what is not set.
 *
 * @since 1.0.0
 */
@ConfigurationProperties(HardwoodWriterConfiguration.PREFIX)
public class HardwoodWriterConfiguration {

    /**
     * The prefix of the configuration.
     */
    public static final String PREFIX = HardwoodConfiguration.PREFIX + ".writer";

    private @Nullable CompressionCodec compression;
    private @Nullable Integer compressionLevel;
    private @Nullable Integer pageTargetBytes;
    private @Nullable Integer pageTargetRows;
    private @Nullable Long rowGroupBufferTargetBytes;
    private @Nullable Long rowGroupTargetRows;
    private @Nullable PrecisionLossPolicy precisionLossPolicy;

    /**
     * @return The codec that files are compressed with. All except UNCOMPRESSED and GZIP need a library on the
     * class path. The default is ZSTD if its library is there, otherwise UNCOMPRESSED.
     */
    public @Nullable CompressionCodec getCompression() {
        return compression;
    }

    /**
     * @param compression The codec
     */
    public void setCompression(@Nullable CompressionCodec compression) {
        this.compression = compression;
    }

    /**
     * @return The level of the codec. It needs compression to be set too. A higher one makes files smaller
     * and writing them slower. The range and the default depend on the codec.
     */
    public @Nullable Integer getCompressionLevel() {
        return compressionLevel;
    }

    /**
     * @param compressionLevel The level
     */
    public void setCompressionLevel(@Nullable Integer compressionLevel) {
        this.compressionLevel = compressionLevel;
    }

    /**
     * @return The size at which a page of a column ends. The default is 1MB.
     */
    public @Nullable Integer getPageTargetBytes() {
        return pageTargetBytes;
    }

    /**
     * @param pageTargetBytes The size in bytes
     */
    public void setPageTargetBytes(@ReadableBytes @Nullable Integer pageTargetBytes) {
        this.pageTargetBytes = pageTargetBytes;
    }

    /**
     * @return The number of records at which a page of a column ends, if it does not reach its size before.
     * The default is 20000.
     */
    public @Nullable Integer getPageTargetRows() {
        return pageTargetRows;
    }

    /**
     * @param pageTargetRows The number of records
     */
    public void setPageTargetRows(@Nullable Integer pageTargetRows) {
        this.pageTargetRows = pageTargetRows;
    }

    /**
     * @return The size of the records in memory at which a row group ends. An open writer needs up to two
     * and a half times as much heap. The default is 128MB.
     */
    public @Nullable Long getRowGroupBufferTargetBytes() {
        return rowGroupBufferTargetBytes;
    }

    /**
     * @param rowGroupBufferTargetBytes The size in bytes
     */
    public void setRowGroupBufferTargetBytes(@ReadableBytes @Nullable Long rowGroupBufferTargetBytes) {
        this.rowGroupBufferTargetBytes = rowGroupBufferTargetBytes;
    }

    /**
     * @return The number of records at which a row group ends, if it does not reach its size before. The
     * default is 1048576.
     */
    public @Nullable Long getRowGroupTargetRows() {
        return rowGroupTargetRows;
    }

    /**
     * @param rowGroupTargetRows The number of records
     */
    public void setRowGroupTargetRows(@Nullable Long rowGroupTargetRows) {
        this.rowGroupTargetRows = rowGroupTargetRows;
    }

    /**
     * @return What happens to a decimal with more digits after the point than its column has. The default is
     * to REJECT it. Times are always truncated to the unit of their column.
     */
    public @Nullable PrecisionLossPolicy getPrecisionLossPolicy() {
        return precisionLossPolicy;
    }

    /**
     * @param precisionLossPolicy The policy
     */
    public void setPrecisionLossPolicy(@Nullable PrecisionLossPolicy precisionLossPolicy) {
        this.precisionLossPolicy = precisionLossPolicy;
    }

    /**
     * Start the configuration of a file with these settings.
     *
     * @return A new builder, to which the settings of the file can be added
     * @throws ConfigurationException if there is a compression level that the codec does not have
     */
    public WriterConfig.Builder newBuilder() {
        WriterConfig.Builder builder = WriterConfig.builder();
        if (compression != null || compressionLevel != null) {
            builder.compression(compression());
        }
        if (pageTargetBytes != null) {
            applySetting("page-target-bytes", () -> builder.pageTargetBytes(pageTargetBytes));
        }
        if (pageTargetRows != null) {
            applySetting("page-target-rows", () -> builder.pageTargetRows(pageTargetRows));
        }
        if (rowGroupBufferTargetBytes != null) {
            applySetting("row-group-buffer-target-bytes", () -> builder.rowGroupBufferTargetBytes(rowGroupBufferTargetBytes));
        }
        if (rowGroupTargetRows != null) {
            applySetting("row-group-target-rows", () -> builder.rowGroupTargetRows(rowGroupTargetRows));
        }
        if (precisionLossPolicy != null) {
            builder.precisionLossPolicy(precisionLossPolicy);
        }
        return builder;
    }

    private static void applySetting(String name, Runnable setter) {
        try {
            setter.run();
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException("[" + PREFIX + "." + name + "] is invalid: " + e.getMessage(), e);
        }
    }

    private Compression compression() {
        if (compression == null) {
            throw new ConfigurationException("[" + PREFIX + ".compression-level] needs [" + PREFIX + ".compression] to be set too");
        }
        Compression codec = Compression.of(compression);
        if (compressionLevel == null) {
            return codec;
        }
        if (codec instanceof Compression.Leveled leveled) {
            try {
                return leveled.level(compressionLevel);
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException("[" + PREFIX + ".compression-level] is invalid for " + compression + ": " + e.getMessage(), e);
            }
        }
        throw new ConfigurationException("[" + PREFIX + ".compression-level] is set, but " + compression + " has no levels");
    }
}
