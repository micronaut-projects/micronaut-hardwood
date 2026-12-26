package io.micronaut.hardwood.shape;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonValue;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.schema.SchemaNode;
import io.micronaut.hardwood.annotation.ParquetSchema;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A type with a value member has the column of that member exactly when Micronaut Serialization writes it as
 * a single value.
 */
@MicronautTest(startApplication = false)
class ValueMemberShapeTest {

    @Test
    void theSchemaHasAGroupWhereSerializationWritesAnObject(ObjectMapper mapper) throws IOException {
        JsonNode json = mapper.writeValueToTree(new Holder(new Getter(), new IgnoredGetter(), new IgnoredMethod(), new IgnoredBackingField(),
            new Component("a", 1), new IgnoredByName(), new AnnotatedField(), new IgnoredField(), Level.HIGH));
        FileSchema schema = ValueMemberShapeTest$HolderParquetSchema.SCHEMA;

        assertEquals(json.size(), schema.getRootNode().children().size());
        for (SchemaNode column : schema.getRootNode().children()) {
            JsonNode value = json.get(column.name());
            assertEquals(value.isObject(), column instanceof SchemaNode.GroupNode, () -> column.name() + " is written as " + value.getValue());
        }
        assertTrue(json.get("ignoredField").isObject());
        assertEquals(1, json.get("level").getIntValue());
        assertEquals(PhysicalType.INT32, schema.getColumn("level").type());
    }

    @ParquetSchema
    @Serdeable
    record Holder(Getter getter, IgnoredGetter ignoredGetter, IgnoredMethod ignoredMethod, IgnoredBackingField ignoredBackingField,
                  Component component, IgnoredByName ignoredByName, AnnotatedField annotatedField, IgnoredField ignoredField, Level level) {
    }

    abstract static class Numbered {
        public int getNumber() {
            return 1;
        }
    }

    @Serdeable
    static class Getter extends Numbered {
        @JsonValue
        public String getText() {
            return "a";
        }
    }

    @Serdeable
    static class IgnoredGetter extends Numbered {
        @JsonIgnore
        @JsonValue
        public String getText() {
            return "a";
        }
    }

    @Serdeable
    static class IgnoredMethod extends Numbered {
        @JsonIgnore
        @JsonValue
        public String text() {
            return "a";
        }
    }

    @Serdeable
    static class IgnoredBackingField extends Numbered {
        @JsonIgnore
        private final String text = "a";

        @JsonValue
        public String getText() {
            return text;
        }
    }

    @Serdeable
    record Component(@JsonIgnore @JsonValue String text, int number) {
    }

    @Serdeable
    @JsonIgnoreProperties("text")
    static class IgnoredByName extends Numbered {
        @JsonValue
        public String getText() {
            return "a";
        }
    }

    @Serdeable
    static class AnnotatedField extends Numbered {
        @JsonValue
        private final String text = "a";

        public String getText() {
            return text;
        }
    }

    @Serdeable
    static class IgnoredField extends Numbered {
        @JsonIgnore
        @JsonValue
        private final String text = "a";

        public String getText() {
            return text;
        }
    }

    @Serdeable
    enum Level {
        LOW, HIGH;

        @JsonIgnore
        @JsonValue
        public int getCode() {
            return ordinal();
        }
    }
}
