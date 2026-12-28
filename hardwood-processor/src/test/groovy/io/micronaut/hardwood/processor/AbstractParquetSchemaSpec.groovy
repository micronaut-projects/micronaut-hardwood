package io.micronaut.hardwood.processor

import dev.hardwood.schema.FileSchema
import io.micronaut.annotation.processing.test.AbstractTypeElementSpec

/**
 * Compiles types and returns the schemas generated for them.
 */
abstract class AbstractParquetSchemaSpec extends AbstractTypeElementSpec {

    protected FileSchema schemaOf(String type, String source) {
        buildClassLoader("test.$type", this.source(source))
            .loadClass("test.${type}ParquetSchema")
            .getField('SCHEMA')
            .get(null) as FileSchema
    }

    /**
     * @return The column names by the names of their constants
     */
    protected Map<String, String> constantsOf(String type, String source) {
        constantsOf(buildClassLoader("test.$type", this.source(source)).loadClass("test.${type}ParquetSchema"))
    }

    protected static Map<String, String> constantsOf(Class<?> schemaClass) {
        schemaClass.fields.findAll { it.type == String }.collectEntries { [it.name, it.get(null)] }
    }

    protected static String source(String types) {
        """
package test;

import com.fasterxml.jackson.annotation.*;
import io.micronaut.hardwood.annotation.*;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.naming.*;
import dev.hardwood.metadata.LogicalType.TimeUnit;
import dev.hardwood.row.PqFile;
import dev.hardwood.writer.ColumnEncoding;
import io.micronaut.json.tree.JsonNode;
import java.math.*;
import java.time.*;
import java.util.*;
import org.jspecify.annotations.Nullable;

$types
"""
    }
}
