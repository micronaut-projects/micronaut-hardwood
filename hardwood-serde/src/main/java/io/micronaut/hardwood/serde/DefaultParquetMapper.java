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
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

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
    private final Map<Argument<?>, ParquetSchemaDefinition<?>> schemaCache = new ConcurrentHashMap<>();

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
    public <T> ParquetRecordWriter<T> writer(OutputFile file, Argument<T> type, ParquetWriteOptions options) throws IOException {
        FileSchema explicitSchema = options.schema();
        ParquetSchemaDefinition<?> definition = explicitSchema != null ? null : definition(type);
        FileSchema schema = explicitSchema != null ? explicitSchema : definition.schema();
        // Before the file is created, so that there is nothing to discard if it fails
        RecordEncoder<T> encoder = new RecordEncoder<>(registry, schema, type, options.view());
        WriterConfig.Builder builder = writerConfiguration.newBuilder();
        if (definition != null) {
            definition.configure(builder);
        }
        Consumer<WriterConfig.Builder> customizer = options.writerConfig();
        if (customizer != null) {
            customizer.accept(builder);
        }
        WriterConfig config = builder.build();
        ParquetFileWriter fileWriter = ParquetFileWriter.create(file, schema, hardwoodContext, config);
        if (!options.metadata().isEmpty()) {
            fileWriter.keyValueMetadata(options.metadata());
        }
        return new DefaultRecordWriter<>(fileWriter, encoder);
    }

    private ParquetSchemaDefinition<?> definition(Argument<?> type) {
        ParquetSchemaDefinition<?> cached = schemaCache.get(type);
        if (cached != null) {
            return cached;
        }
        ParquetSchemaDefinition<?> resolved = lookupDefinition(type);
        if (resolved == null) {
            throw new IllegalArgumentException("There is no Parquet schema for [" + type.getTypeString(false) + "]. "
                // The processor does not accept a generic type
                + (type.getTypeParameters().length == 0 && type.getType().getTypeParameters().length == 0
                    ? "Annotate the type with @ParquetSchema and add micronaut-hardwood-processor to the annotation processors, or declare"
                    : "Declare")
                + " a bean of the type ParquetSchemaDefinition<" + type.getTypeString(true) + ">");
        }
        schemaCache.putIfAbsent(type, resolved);
        return resolved;
    }

    private @Nullable ParquetSchemaDefinition<?> lookupDefinition(Argument<?> type) {
        // However it was registered, the schema of the type comes before one for any type arguments
        ParquetSchemaDefinition<?> exact = lookupDefinition(new SchemaOfTypeQualifier(type, true));
        return exact != null ? exact : lookupDefinition(new SchemaOfTypeQualifier(type, false));
    }

    @SuppressWarnings("rawtypes")
    private @Nullable ParquetSchemaDefinition<?> lookupDefinition(SchemaOfTypeQualifier qualifier) {
        ParquetSchemaDefinition<?> declared = beanContext.findBean(ParquetSchemaDefinition.class, qualifier).orElse(null);
        if (declared != null) {
            return declared;
        }
        // The bean of an instance that was registered with the context has no type arguments
        List<ParquetSchemaDefinition> registered = qualifier.select(beanContext.getBeanDefinitions(ParquetSchemaDefinition.class).stream()
            .filter(definition -> definition.getTypeArguments(ParquetSchemaDefinition.class).isEmpty())
            .map(definition -> (ParquetSchemaDefinition) beanContext.getBean(definition))
            .toList());
        if (registered.size() > 1) {
            throw new IllegalArgumentException("There are " + registered.size() + " registered Parquet schemas for [" + qualifier.type().getTypeString(false) + "]");
        }
        return registered.isEmpty() ? null : registered.getFirst();
    }

    @Override
    public <T> ParquetRecordReader<T> reader(InputFile file, Argument<T> type, ParquetReadOptions options) throws IOException {
        return reader(List.of(file), type, options);
    }

    @Override
    public <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Argument<T> type, ParquetReadOptions options) throws IOException {
        ParquetFileReader reader = ParquetFileReader.openAll(files, hardwoodContext);
        try {
            if (files.size() > 1 && (options.rowGroupFilter() != null || options.tail() != null)) {
                throw new IllegalArgumentException("A row group filter and tail are for a single file, but there are " + files.size());
            }
            return new DefaultRecordReader<>(reader, new RecordDecoder<>(registry, reader.getFileSchema(), type, options.view()), options);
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
