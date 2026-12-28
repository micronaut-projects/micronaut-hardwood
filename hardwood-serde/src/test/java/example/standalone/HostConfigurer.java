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
package example.standalone;

import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.ApplicationContextConfigurer;
import io.micronaut.context.BeanResolutionCustomizer;
import io.micronaut.context.annotation.ContextConfigurer;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.QualifiedBeanType;

import java.util.List;
import java.util.Map;

/**
 * Changes every application context so that it has no mapper, in the way that the system property names.
 */
@ContextConfigurer
public class HostConfigurer implements ApplicationContextConfigurer {

    static final String CHANGE = "example.host-configurer";

    @Override
    public void configure(ApplicationContextBuilder builder) {
        switch (System.getProperty(CHANGE, "")) {
            case "configuration" -> builder.properties(Map.of("micronaut.hardwood.threads", -1));
            case "definitions" -> builder.beanDefinitionsProvider(classLoader -> List.of());
            case "resolution" -> builder.beanResolutionCustomizer(new BeanResolutionCustomizer() {
                @Override
                public boolean isCandidateBean(Argument<?> beanType, QualifiedBeanType<?> candidate) {
                    return false;
                }
            });
            case "scopes" -> builder.customScopeRegistry(context -> {
                throw new IllegalStateException("No scopes");
            });
            default -> {
                // Other tests need contexts that are not changed
            }
        }
    }
}
