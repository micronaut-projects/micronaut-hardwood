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

import dev.hardwood.InputFile;
import dev.hardwood.OutputFile;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.env.PropertySource;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.inject.QualifiedBeanType;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A mapper for code that has no application context. It has one of its own, with the beans of this module and
 * Micronaut Serialization, the classes that define a schema, and what is in the packages that it is created for.
 *
 * @param context The context, which belongs to the mapper
 * @param mapper  The mapper in the context
 */
@Internal
record StandaloneParquetMapper(ApplicationContext context, ParquetMapper mapper) implements ParquetMapper.CloseableParquetMapper {

    private static final List<String> PACKAGES = List.of(
        "io.micronaut.hardwood",
        "io.micronaut.serde",
        // The serializers for the types of Scala
        "io.micronaut.scala.serde",
        // For interfaces that hold configuration
        "io.micronaut.aop",
        "io.micronaut.runtime.context.env"
    );

    private static @Nullable ParquetMapper defaultMapper;

    /**
     * @return The mapper that is shared by all callers and never closed. Hardwood's threads are daemons, so it
     * does not keep the JVM from exiting
     */
    static synchronized ParquetMapper getDefault() {
        ParquetMapper mapper = defaultMapper;
        if (mapper == null) {
            // Without the context, so that nobody closes it
            mapper = create(Map.of(), List.of()).mapper();
            defaultMapper = mapper;
        }
        return mapper;
    }

    /**
     * @param configuration The configuration
     * @param packages      The packages with beans for the mapper
     * @return A new mapper
     */
    static StandaloneParquetMapper create(Map<String, Object> configuration, List<String> packages) {
        List<String> prefixes = new ArrayList<>();
        PACKAGES.forEach(name -> prefixes.add(name + "."));
        packages.forEach(name -> prefixes.add(name + "."));
        ApplicationContextBuilder builder = ApplicationContext.builder()
            .beansPredicate(bean -> isIncluded(bean, prefixes))
            .beanConfigurationsPredicate(beans -> startsWithAny(beans.getName() + ".", prefixes))
            .eventsEnabled(false)
            .eagerBeansEnabled(false)
            .deducePackage(false)
            .bootstrapEnvironment(false)
            .deduceCloudEnvironment(false)
            .enableDefaultPropertySources(false);
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader != null) {
            builder.classLoader(classLoader);
        }
        if (!configuration.isEmpty()) {
            builder.propertySources(PropertySource.of("parquet-mapper", configuration));
        }
        ApplicationContext context = builder.start();
        try {
            return new StandaloneParquetMapper(context, context.getBean(ParquetMapper.class));
        } catch (RuntimeException e) {
            context.close();
            throw e;
        }
    }

    private static boolean isIncluded(QualifiedBeanType<?> bean, List<String> prefixes) {
        // The definition is in the package of the class that declares the bean. The type of a bean that a factory
        // makes can be in any package
        if (startsWithAny(bean.getClass().getName(), prefixes)) {
            return true;
        }
        // A schema that is a class of its own, as all generated ones are. The interface is the type of one that a
        // factory makes
        Class<?> type = bean.getBeanType();
        return type != ParquetSchemaDefinition.class && ParquetSchemaDefinition.class.isAssignableFrom(type);
    }

    private static boolean startsWithAny(String name, List<String> prefixes) {
        return prefixes.stream().anyMatch(name::startsWith);
    }

    @Override
    public <T> ParquetRecordWriter<T> writer(OutputFile file, Argument<T> type, ParquetWriteOptions options) throws IOException {
        return mapper.writer(file, type, options);
    }

    @Override
    public <T> ParquetRecordReader<T> reader(InputFile file, Argument<T> type, ParquetReadOptions options) throws IOException {
        return mapper.reader(file, type, options);
    }

    @Override
    public <T> ParquetRecordReader<T> reader(List<? extends InputFile> files, Argument<T> type, ParquetReadOptions options) throws IOException {
        return mapper.reader(files, type, options);
    }

    @Override
    public void close() {
        context.close();
    }
}
