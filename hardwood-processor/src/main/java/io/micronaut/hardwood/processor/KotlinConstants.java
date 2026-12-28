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
package io.micronaut.hardwood.processor;

import io.micronaut.core.annotation.Internal;
import io.micronaut.hardwood.processor.ColumnType.Column;

import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Declares the constants with the column names in a Kotlin source. The Kotlin generator of SourceGen can only
 * write them as ordinary properties, which cannot be used in annotations, and writes some texts in a form that
 * is no constant. So it is given placeholders, which are replaced here.
 */
@Internal
final class KotlinConstants {

    // It is random, so that it cannot be a part of a column name, which is in the source too
    private static final String PLACEHOLDER = "column-" + UUID.randomUUID() + "-";
    // The generator wraps a long line after the equals sign, and qualifies the type if the package has a String
    private static final Pattern PROPERTY = Pattern.compile("\\b(val [^=\\n]+=)\\s+\"" + PLACEHOLDER + "(\\d+)\"");

    private KotlinConstants() {
    }

    /**
     * The value to generate the constant of a column with.
     *
     * @param index The index of the column
     * @return The placeholder
     */
    static String placeholder(int index) {
        return PLACEHOLDER + index;
    }

    /**
     * Turn the properties with placeholders into constants with the names of the columns.
     *
     * @param source  The generated source
     * @param columns The columns
     * @return The source with constants
     */
    static String declare(String source, List<Column> columns) {
        String declared = PROPERTY.matcher(source).replaceAll(match -> Matcher.quoteReplacement(
            "const " + match.group(1) + " " + literal(columns.get(Integer.parseInt(match.group(2))).name())));
        if (declared.contains(PLACEHOLDER)) {
            throw new IllegalStateException("The generated source declares a column name in an unknown form");
        }
        return declared;
    }

    private static String literal(String value) {
        StringBuilder literal = new StringBuilder("\"");
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"', '\\', '$' -> literal.append('\\').append(character);
                default -> {
                    if (Character.isISOControl(character)) {
                        literal.append("\\u%04x".formatted((int) character));
                    } else {
                        literal.append(character);
                    }
                }
            }
        }
        return literal.append('"').toString();
    }
}
