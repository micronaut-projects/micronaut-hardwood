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
import io.micronaut.context.ApplicationContextConfiguration;
import io.micronaut.context.ApplicationContextConfigurer;
import io.micronaut.context.DefaultApplicationContextBuilder;
import io.micronaut.context.env.EnvironmentNamesDeducer;
import io.micronaut.context.env.EnvironmentPackagesDeducer;
import io.micronaut.context.env.PropertySource;
import io.micronaut.context.env.PropertySourcesLocator;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.hardwood.ParquetSchemaDefinition;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.QualifiedBeanType;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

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
    @SuppressWarnings("java:S2095") // The caller closes the mapper, and the default one stays open
    static StandaloneParquetMapper create(Map<String, Object> configuration, List<String> packages) {
        List<String> prefixes = new ArrayList<>();
        PACKAGES.forEach(name -> prefixes.add(name + "."));
        packages.forEach(name -> prefixes.add(name + "."));
        ClassLoader contextClassLoader = Thread.currentThread().getContextClassLoader();
        ClassLoader classLoader = contextClassLoader == null ? StandaloneParquetMapper.class.getClassLoader() : contextClassLoader;
        ApplicationContext context = new IsolatedContextBuilder(classLoader, bean -> isIncluded(bean, prefixes)).build();
        context.getEnvironment().addPropertySource(PropertySource.of("parquet-mapper", configuration));
        ParquetMapper mapper;
        try {
            context.start();
            mapper = context.getBean(ParquetMapper.class);
        } catch (RuntimeException e) {
            context.close();
            throw e;
        }
        return new StandaloneParquetMapper(context, mapper);
    }

    private static boolean isIncluded(QualifiedBeanType<?> bean, List<String> prefixes) {
        // The definition is in the package of the class that declares the bean. The type of a bean that a factory
        // makes can be in any package
        if (startsWithAny(bean.getClass().getName(), prefixes)) {
            return true;
        }
        // A schema that is a class of its own, as all generated ones are, and not made by a factory
        Class<?> type = bean.getBeanType();
        return ParquetSchemaDefinition.class.isAssignableFrom(type)
            && bean instanceof BeanDefinition<?> definition
            && definition.getDeclaringType().filter(type::equals).isPresent();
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

    /**
     * Builds a context that does not depend on the program it is in. A builder applies every
     * {@link ApplicationContextConfigurer} on the class path when it is created, and a context always reads the
     * names of the active environments. So this one hands only its own settings to the context, and the defaults for
     * the others.
     */
    private static final class IsolatedContextBuilder extends DefaultApplicationContextBuilder {

        IsolatedContextBuilder(ClassLoader classLoader, Predicate<QualifiedBeanType<?>> beans) {
            ApplicationContextConfiguration defaults = List::of;
            beanDefinitionsProvider(defaults.getBeanDefinitionsProvider());
            beanResolutionCustomizer(defaults.beanResolutionCustomizer());
            beanResolutionTrace(defaults.getTraceConfiguration());
            customScopeRegistry(defaults.customScopeRegistryFactory());
            allowEmptyProviders(defaults.isAllowEmptyProviders());
            // The one for the class loader
            resourceResolver(null);
            classLoader(classLoader);
            beansPredicate(beans);
            // One that is disabled has to disable the beans in its package, wherever they come from
            beanConfigurationsPredicate(configuration -> true);
            eventsEnabled(false);
            eagerBeansEnabled(false);
            bootstrapEnvironment(false);
            enableDefaultPropertySources(false);
        }

        /**
         * Without what else is in the builder, such as properties.
         */
        @Override
        public ApplicationContext build() {
            return newApplicationContext();
        }

        @Override
        public Optional<ApplicationContextConfigurer> getContextConfigurer() {
            return Optional.empty();
        }

        @Override
        public List<String> getEnvironments() {
            return List.of();
        }

        @Override
        public EnvironmentNamesDeducer getEnvironmentNamesDeducer() {
            return Set::of;
        }

        @Override
        public EnvironmentPackagesDeducer getPackageDeducer() {
            return List::of;
        }

        @Override
        public List<PropertySourcesLocator> getPropertySourcesLocators() {
            return List.of();
        }

        @Override
        public Set<Class<? extends Annotation>> getEagerInitAnnotated() {
            return Set.of();
        }
    }
}
