package io.micronaut.hardwood;

import dev.hardwood.HardwoodContext;
import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.InputFile;
import dev.hardwood.MetadataSource;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.ParsedFooter;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.exceptions.BeanInstantiationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HardwoodContextFactoryTest {

    @Test
    void theApplicationCanSupplyTheFooters() throws IOException {
        List<String> files = new ArrayList<>();
        MetadataSource source = file -> {
            files.add(file.name());
            return ParsedFooter.readFrom(file);
        };
        InputFile file = file();
        try (ApplicationContext context = ApplicationContext.builder().start()) {
            context.registerSingleton(MetadataSource.class, source);
            assertEquals(1, rows(file, context.getBean(HardwoodContext.class)));
        }
        assertEquals(List.of(file.name()), files);
    }

    @SuppressWarnings("removal")
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void theNumberOfThreads(int threads) throws IOException {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.hardwood.threads", threads))) {
            HardwoodContext hardwood = context.getBean(HardwoodContext.class);
            assertEquals(1, rows(file(), hardwood));
            if (threads == 0) {
                assertThrows(UnsupportedOperationException.class, hardwood::executor);
            } else {
                assertEquals(threads, assertInstanceOf(ThreadPoolExecutor.class, hardwood.executor()).getMaximumPoolSize());
            }
        }
    }

    @Test
    void theNumberOfThreadsCannotBeNegative() {
        try (ApplicationContext context = ApplicationContext.run(Map.of("micronaut.hardwood.threads", -1))) {
            BeanInstantiationException e = assertThrows(BeanInstantiationException.class, () -> context.getBean(HardwoodContext.class));
            assertTrue(e.getMessage().contains("[micronaut.hardwood.threads] must be zero or greater, but was -1"), e.getMessage());
        }
    }

    private static long rows(InputFile file, HardwoodContext context) throws IOException {
        try (ParquetFileReader reader = ParquetFileReader.open(file, context)) {
            return reader.getFileMetaData().numRows();
        }
    }

    private static InputFile file() throws IOException {
        FileSchema schema = FileSchema.builder("item").primitive("id", PhysicalType.INT32, RepetitionType.REQUIRED).build();
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema)) {
            writer.rowWriter().writeRow(row -> row.setInt("id", 1));
        }
        return InputFile.of(file.buffer());
    }
}
