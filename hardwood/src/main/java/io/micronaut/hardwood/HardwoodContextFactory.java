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
import dev.hardwood.MetadataSource;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

/**
 * Creates the context whose threads all readers and writers of an application share. It is closed when the
 * application stops.
 */
@Internal
@Factory
final class HardwoodContextFactory {

    /**
     * @param configuration  The configuration
     * @param metadataSource The source of the footers, if the application has one
     * @return The context
     */
    @Singleton
    @Requires(missingBeans = HardwoodContext.class)
    @Bean(preDestroy = "close")
    HardwoodContext hardwoodContext(HardwoodConfiguration configuration, @Nullable MetadataSource metadataSource) {
        Integer threads = configuration.getThreads();
        if (threads != null && threads < 0) {
            throw new ConfigurationException("[" + HardwoodConfiguration.PREFIX + ".threads] must be zero or greater, but was " + threads);
        }
        HardwoodContext.Builder context = HardwoodContext.builder();
        if (threads != null) {
            context.threads(threads);
        }
        if (metadataSource != null) {
            context.metadataSource(metadataSource);
        }
        return context.build();
    }
}
