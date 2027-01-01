import { InputFile, OutputFile } from "java:dev.hardwood";
import { ParquetMapper } from "java:io.micronaut.hardwood.serde";
import { Controller, Get } from "java:io.micronaut.http.annotation";
import { TaskExecutors } from "java:io.micronaut.scheduling";
import { ExecuteOn } from "java:io.micronaut.scheduling.annotation";
import { Thread } from "java:java.lang";
import { Person } from "../docs/Person";
import { temporaryFile } from "../TemporaryFiles";

@Controller("/people")
export class PeopleController {
    constructor(private readonly parquet: ParquetMapper) {
    }

    @Get("/names")
    @ExecuteOn(TaskExecutors.BLOCKING)
    names(): string {
        const thread = Thread.currentThread().isVirtual() ? "a virtual thread" : "an event loop";
        const file = temporaryFile("people.parquet");
        const people = this.parquet.writer(OutputFile.of(file), Person);
        try {
            people.writeAll([new Person(1, "Ada"), new Person(2, "Grace")]);
        } finally {
            people.close();
        }
        const reader = this.parquet.reader(InputFile.of(file), Person);
        try {
            const names = Array.from(reader, person => person.name);
            return `${names.join()} on ${thread}`;
        } finally {
            reader.close();
        }
    }
}
