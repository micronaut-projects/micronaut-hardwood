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

import io.micronaut.context.annotation.ConfigurationProperties;
import org.jspecify.annotations.Nullable;

/**
 * The configuration of the {@link dev.hardwood.HardwoodContext} that readers and writers share.
 *
 * @since 1.0.0
 */
@ConfigurationProperties(HardwoodConfiguration.PREFIX)
public class HardwoodConfiguration {

    /**
     * The prefix of the configuration.
     */
    public static final String PREFIX = "micronaut.hardwood";

    private @Nullable Integer threads;

    /**
     * @return The number of threads that encode the files that are written and decode those that are read.
     * With zero, the threads that call a reader or writer do this work. The default is the number of
     * available processors.
     */
    public @Nullable Integer getThreads() {
        return threads;
    }

    /**
     * @param threads The number of threads, zero or greater
     */
    public void setThreads(@Nullable Integer threads) {
        this.threads = threads;
    }
}
