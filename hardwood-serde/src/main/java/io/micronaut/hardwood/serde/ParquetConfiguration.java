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

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TimeZone;

/**
 * The serialization settings for Parquet. The schema of a type is generated when it is compiled, so the
 * settings an application chooses for its JSON must not change which columns are written or what they
 * hold. Everything that could is fixed to the value that the schema was generated for.
 */
@Internal
final class ParquetConfiguration {

    private ParquetConfiguration() {
    }

    /**
     * The settings for all values.
     *
     * @param application The settings of the application
     */
    record Values(SerdeConfiguration application) implements SerdeConfiguration {

        @Override
        public Optional<String> getDateFormat() {
            return Optional.empty();
        }

        @Override
        public TimeShape getTimeWriteShape() {
            return TimeShape.STRING;
        }

        @Override
        public NumericTimeUnit getNumericTimeUnit() {
            return NumericTimeUnit.SECONDS;
        }

        @Override
        public boolean isWriteBinaryAsArray() {
            return false;
        }

        @Override
        public Optional<Locale> getLocale() {
            return Optional.empty();
        }

        @Override
        public Optional<TimeZone> getTimeZone() {
            return Optional.empty();
        }

        @Override
        public List<String> getIncludedIntrospectionPackages() {
            return application.getIncludedIntrospectionPackages();
        }

        @Override
        public int getMaximumNestingDepth() {
            return application.getMaximumNestingDepth();
        }
    }

    /**
     * The settings for writing. A property that is left out would be null in the file, which is not the
     * same as an empty list, and not possible at all for a required column.
     *
     * @param application The settings of the application
     */
    record Writing(SerializationConfiguration application) implements SerializationConfiguration {

        @Override
        public SerdeConfig.SerInclude getInclusion() {
            return SerdeConfig.SerInclude.ALWAYS;
        }

        @Override
        public boolean isAlwaysSerializeErrorsAsList() {
            return application.isAlwaysSerializeErrorsAsList();
        }

        @Override
        public boolean disableGeneratedSerializer() {
            return application.disableGeneratedSerializer();
        }
    }

    /**
     * The settings for reading. Columns that a type does not have are not read from the file at all, so
     * they cannot be refused, and there is no value that could be mistaken for a list.
     *
     * @param application The settings of the application
     */
    record Reading(DeserializationConfiguration application) implements DeserializationConfiguration {

        @Override
        public boolean isIgnoreUnknown() {
            return true;
        }

        @Override
        public int getArraySizeThreshold() {
            return application.getArraySizeThreshold();
        }

        @Override
        public boolean isStrictNullable() {
            return application.isStrictNullable();
        }

        @Override
        public boolean isFailOnNullForPrimitives() {
            return application.isFailOnNullForPrimitives();
        }

        @Override
        public boolean isSubtypesRequireDefaultImpl() {
            return application.isSubtypesRequireDefaultImpl();
        }

        @Override
        public boolean acceptCaseInsensitiveEnums() {
            return application.acceptCaseInsensitiveEnums();
        }

        @Override
        public boolean readUnknownEnumValuesAsNull() {
            return application.readUnknownEnumValuesAsNull();
        }

        @Override
        public boolean readUnknownEnumValuesUsingDefaultValue() {
            return application.readUnknownEnumValuesUsingDefaultValue();
        }

        @Override
        public boolean disableGeneratedDeserializer() {
            return application.disableGeneratedDeserializer();
        }
    }
}
