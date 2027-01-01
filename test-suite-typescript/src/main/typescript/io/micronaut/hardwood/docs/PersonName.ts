import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class PersonName {
    constructor(readonly name: string) {
    }
}
