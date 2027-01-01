import { InputFile, OutputFile } from "java:dev.hardwood";
import { ParquetMapper } from "java:io.micronaut.hardwood.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Path } from "java:java.nio.file";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { temporaryFile } from "../TemporaryFiles";
import { Person } from "./Person";

@MicronautTest({ startApplication: false })
export class StandaloneTest {

    @Test
    theDefaultMapper(): void {
        const path = temporaryFile("people.parquet");
        // tag::default[]
        const parquet = ParquetMapper.getDefault();
        const people = parquet.writer(OutputFile.of(path), Person);
        try {
            people.write(new Person(1, "Ada"));
        } finally {
            people.close();
        }
        // end::default[]

        Assertions.assertEquals("Ada", this.readNames(path).join());
    }

    @Test
    aMapperWithAConfiguration(): void {
        const path = temporaryFile("people.parquet");
        const employees = [new Person(1, "Ada"), new Person(2, "Grace")];
        // tag::create[]
        const parquet = ParquetMapper.create({ "micronaut.hardwood.threads": 2 }, "com.example.parquet");
        try {
            const people = parquet.writer(OutputFile.of(path), Person);
            try {
                people.writeAll(employees);
            } finally {
                people.close();
            }
        } finally {
            parquet.close();
        }
        // end::create[]

        Assertions.assertEquals("Ada,Grace", this.readNames(path).join());
    }

    private readNames(path: Path): string[] {
        const people = ParquetMapper.getDefault().reader(InputFile.of(path), Person);
        try {
            return Array.from(people, person => person.name);
        } finally {
            people.close();
        }
    }
}
