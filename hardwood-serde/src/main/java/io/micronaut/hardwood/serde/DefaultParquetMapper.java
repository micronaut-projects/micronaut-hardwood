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

import dev.hardwood.HardwoodContext;
import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.WriterConfig;
import io.micronaut.context.BeanContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.HardwoodWriterConfiguration;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import jakarta.inject.Singleton;

import java.io.IOException;

/**
 * The mapper that reads and writes with the shared {@link HardwoodContext}.
 */
@Internal
@Singleton
final class DefaultParquetMapper implements ParquetMapper {

    private final BeanContext beanContext;
    private final HardwoodContext hardwoodContext;
    private final HardwoodWriterConfiguration writerConfiguration;
    private final ParquetSerdeRegistry registry;

    @SuppressWarnings("checkstyle:ParameterNumber")
    DefaultParquetMapper(BeanContext beanContext,
                         HardwoodContext hardwoodContext,
                         HardwoodWriterConfiguration writerConfiguration,
                         SerdeIntrospections introspections,
                         ConversionService conversionService,
                         SerdeConfiguration serdeConfiguration,
                         SerializationConfiguration serializationConfiguration,
                         DeserializationConfiguration deserializationConfiguration) {
        this.beanContext = beanContext;
        this.hardwoodContext = hardwoodContext;
        this.writerConfiguration = writerConfiguration;
        this.registry = new ParquetSerdeRegistry(beanContext, introspections, conversionService,
            serdeConfiguration, serializationConfiguration, deserializationConfiguration);
    }

    @Override
    public <T> ParquetRecordWriter<T> writer(OutputFile file, Argument<T> type) throws IOException {
        ParquetSchemaDefinition<?> definition = definition(type);
        FileSchema schema = definition.schema();
        // Before the file is created, so that there is nothing to discard if it fails
        RecordEncoder<T> encoder = new RecordEncoder<>(registry, schema, type);
        WriterConfig config = definition.configure(writerConfiguration.newBuilder()).build();
        return new DefaultRecordWriter<>(ParquetFileWriter.create(file, schema, hardwoodContext, config), encoder);
    }

    private ParquetSchemaDefinition<?> definition(Argument<?> type) {
        return beanContext.findBean(ParquetSchemaDefinition.class, new SchemaOfTypeQualifier(type))
            .orElseThrow(() -> new IllegalArgumentException("There is no Parquet schema for [" + type.getTypeString(false) + "]. "
                // The processor does not accept a generic type
                + (type.getTypeParameters().length == 0 && type.getType().getTypeParameters().length == 0
                    ? "Annotate the type with @ParquetSchema and add micronaut-hardwood-processor to the annotation processors, or declare"
                    : "Declare")
                + " a bean of the type ParquetSchemaDefinition<" + type.getTypeString(true) + ">"));
    }

    @Override
    public <T> ParquetRecordReader<T> reader(InputFile file, Argument<T> type) throws IOException {
        ParquetFileReader reader = ParquetFileReader.open(file, hardwoodContext);
        try {
            return new DefaultRecordReader<>(reader, new RecordDecoder<>(registry, reader.getFileSchema(), type));
        } catch (Throwable e) {
            try {
                reader.close();
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }
}
