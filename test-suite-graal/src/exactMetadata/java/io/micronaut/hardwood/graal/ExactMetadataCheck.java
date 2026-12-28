package io.micronaut.hardwood.graal;

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.CompressionCodec;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.Compression;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.WriterConfig;
import net.jpountz.lz4.LZ4Factory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Runs in a native image that fails for everything that is looked for and not registered, even if it is optional.
 * It is not a test, because JUnit looks for much that is not registered.
 */
public final class ExactMetadataCheck {

    private static final FileSchema SCHEMA = FileSchema.builder("reading")
        .primitive("id", PhysicalType.INT64, RepetitionType.REQUIRED)
        .build();

    private ExactMetadataCheck() {
    }

    public static void main(String[] args) throws IOException {
        // Hardwood looks for zstd-jni, which is not on the class path, and would compress with it by default
        check(CompressionCodec.UNCOMPRESSED, WriterConfig.builder().build());
        for (CompressionCodec codec : List.of(CompressionCodec.SNAPPY, CompressionCodec.LZ4_RAW, CompressionCodec.BROTLI)) {
            check(codec, WriterConfig.builder().compression(Compression.of(codec)).build());
        }
        // Files are also right without its native library, because lz4-java then uses Java without an error
        System.out.println("LZ4 uses " + LZ4Factory.nativeInstance());
    }

    private static void check(CompressionCodec codec, WriterConfig config) throws IOException {
        Path directory = Files.createTempDirectory("hardwood");
        Path path = directory.resolve("readings.parquet");
        try {
            try (ParquetFileWriter writer = ParquetFileWriter.create(OutputFile.of(path), SCHEMA, config)) {
                writer.rowWriter().writeRow(row -> row.setLong("id", 1));
            }
            try (ParquetFileReader reader = ParquetFileReader.open(InputFile.of(path)); RowReader rows = reader.rowReader()) {
                rows.next();
                CompressionCodec actual = reader.getFileMetaData().rowGroups().getFirst().columns().getFirst().metaData().codec();
                if (rows.getLong("id") != 1 || actual != codec) {
                    throw new IllegalStateException("Expected a file with " + codec + " but got " + actual);
                }
            }
            System.out.println(codec + " works");
        } finally {
            Files.deleteIfExists(path);
            Files.delete(directory);
        }
    }
}
