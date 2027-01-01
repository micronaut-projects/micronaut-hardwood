import { InputFile, OutputFile } from "java:dev.hardwood";
import { FilterPredicate } from "java:dev.hardwood.reader";
import { RowWriteResult } from "java:dev.hardwood.writer";
import { PersonParquetSchema } from "java:io.micronaut.hardwood.docs";
import { ParquetMapper, ParquetReadOptions } from "java:io.micronaut.hardwood.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Path } from "java:java.nio.file";
import { LocalDate } from "java:java.time";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { temporaryFile } from "../TemporaryFiles";
import { Person } from "./Person";
import { PersonName } from "./PersonName";

@MicronautTest({ startApplication: false })
export class PersonMapperTest {

    // tag::inject[]
    @Inject private parquet!: ParquetMapper;

    // end::inject[]

    @Test
    writesAndReadsRecords(): void {
        const path = temporaryFile("people.parquet");
        // tag::write[]
        const people = this.parquet.writer(OutputFile.of(path), Person);
        try {
            people.write(new Person(1, "Ada", LocalDate.of(2026, 1, 5), ["555-0100", "555-0101"]));
            people.write(new Person(2, "Grace"));
        } finally {
            people.close();
        }
        // end::write[]

        const names = this.readNames(path);
        Assertions.assertEquals("Ada,Grace", names.join());

        const reader = this.parquet.reader(InputFile.of(path), Person);
        try {
            const [ada, grace] = Array.from(reader);
            Assertions.assertEquals(new Person(1, "Ada", LocalDate.of(2026, 1, 5), ["555-0100", "555-0101"]), ada);
            Assertions.assertEquals(new Person(2, "Grace"), grace);
        } finally {
            reader.close();
        }
    }

    private readNames(path: Path): string[] {
        const names: string[] = [];
        // tag::read[]
        const people = this.parquet.reader(InputFile.of(path), Person);
        try {
            for (const person of people) {
                names.push(person.name);
            }
        } finally {
            people.close();
        }
        // end::read[]
        return names;
    }

    @Test
    writesAllRecordsOrNone(): void {
        const path = temporaryFile("people.parquet");
        const employees = [new Person(1, "Ada"), new Person(2, "Grace")];
        // tag::writeAll[]
        const people = this.parquet.writer(OutputFile.of(path), Person);
        try {
            people.writeAll(employees);
        } finally {
            people.close();
        }
        // end::writeAll[]

        Assertions.assertEquals("Ada,Grace", this.sortedNames(path).join());
    }

    private sortedNames(path: Path): string[] {
        let names: string[];
        // tag::stream[]
        const people = this.parquet.reader(InputFile.of(path), PersonName);
        try {
            names = Array.from(people, person => person.name).sort();
        } finally {
            people.close();
        }
        // end::stream[]
        return names;
    }

    @Test
    readsSeveralFiles(): void {
        const january = temporaryFile("january.parquet");
        const february = temporaryFile("february.parquet");
        this.writePeople(january, [new Person(1, "Ada", LocalDate.of(2026, 1, 5)), new Person(2, "Grace", LocalDate.of(2026, 1, 20))]);
        this.writePeople(february, [new Person(3, "Alan", LocalDate.of(2026, 2, 2))]);

        let names: string[];
        // tag::files[]
        const files = InputFile.ofPaths(january, february);
        const options = ParquetReadOptions.builder()
            .filter(FilterPredicate.gtEq(PersonParquetSchema.HIRED, LocalDate.of(2026, 1, 15)))
            .build();
        const people = this.parquet.reader(files, PersonName, options);
        try {
            names = Array.from(people, person => person.name);
        } finally {
            people.close();
        }
        // end::files[]
        Assertions.assertEquals("Grace,Alan", names.join());
    }

    private writePeople(path: Path, records: Person[]): void {
        const people = this.parquet.writer(OutputFile.of(path), Person);
        try {
            people.writeAll(records);
        } finally {
            people.close();
        }
    }

    @Test
    leavesOutARecordThatDoesNotFit(): void {
        const path = temporaryFile("people.parquet");
        const employees = [new Person(1, "Ada"), new Person(2, null!)];
        const problems: string[] = [];
        // tag::tryWrite[]
        const people = this.parquet.writer(OutputFile.of(path), Person);
        try {
            for (const person of employees) {
                const result = people.tryWrite(person);
                if (result instanceof RowWriteResult.Rejected) {
                    problems.push(`${person.id}: ${result.fieldPath()}`);
                }
            }
        } finally {
            people.close();
        }
        // end::tryWrite[]

        Assertions.assertEquals("2: name", problems.join());
        Assertions.assertEquals("Ada", this.readNames(path).join());
    }
}
