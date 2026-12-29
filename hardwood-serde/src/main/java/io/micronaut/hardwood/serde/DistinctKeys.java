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
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Checks the keys of one map. Micronaut Serialization converts them from text, and keeps the last value of those
 * that become the same key.
 */
@Internal
final class DistinctKeys {

    /**
     * A map of Scala is not one of Java, and its class may not be there, so it is known by its name.
     */
    private static final Set<String> MAP_TYPES = Set.of("java.util.Map", "scala.collection.Map");

    /**
     * Whether a class is a map.
     */
    private static final ClassValue<Boolean> MAPS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return MAP_TYPES.contains(type.getName())
                || type.getSuperclass() != null && get(type.getSuperclass())
                || Arrays.stream(type.getInterfaces()).anyMatch(this::get);
        }
    };

    private final ConversionService conversionService;
    private final Argument<?> type;
    private final boolean zeroUnsigned;
    private final String place;
    private final Map<Object, String> converted = new HashMap<>();

    private DistinctKeys(ConversionService conversionService, Argument<?> type, boolean zeroUnsigned, String place) {
        this.conversionService = conversionService;
        this.type = type;
        this.zeroUnsigned = zeroUnsigned;
        this.place = place;
    }

    /**
     * @param type The type of an object
     * @return The type of its keys if it is a map, or else {@code Object}, because then its type parameters have
     * another meaning
     */
    static Class<?> keyType(Argument<?> type) {
        return key(type).getType();
    }

    private static Argument<?> key(Argument<?> type) {
        Argument<?>[] parameters = type.getTypeParameters();
        return parameters.length == 2 && MAPS.get(type.getType()) ? parameters[0] : Argument.OBJECT_ARGUMENT;
    }

    /**
     * @param type The type of a map
     * @return Whether zero and negative zero are the same key in it. Scala compares numbers by value, and Java does not
     */
    static boolean isZeroUnsigned(Argument<?> type) {
        Class<?> keyType = keyType(type);
        return (keyType == Double.class || keyType == Float.class) && !Map.class.isAssignableFrom(type.getType());
    }

    /**
     * @param conversionService Converts the keys
     * @param type              The type of the object, which may be a map
     * @param place             Where the map is, for error messages
     * @return The check, or {@code null} if the keys stay text
     */
    static @Nullable DistinctKeys of(ConversionService conversionService, Argument<?> type, String place) {
        Argument<?> key = key(type);
        return key.isInstance("") ? null : new DistinctKeys(conversionService, key, isZeroUnsigned(type), place);
    }

    /**
     * @param name The text of the next key
     * @throws SerdeException if another text became the same key
     */
    void add(String name) throws SerdeException {
        // The deserializer reports a key that cannot be converted
        Object key = conversionService.convert(name, type).orElse(null);
        if (zeroUnsigned && key instanceof Number number && number.doubleValue() == 0) {
            key = 0;
        }
        String other = key == null ? null : converted.put(key, name);
        if (other != null && !other.equals(name)) {
            throw new SerdeException("The keys [" + other + "] and [" + name + "] in " + place + " are the same " + type.getType().getSimpleName());
        }
    }
}
