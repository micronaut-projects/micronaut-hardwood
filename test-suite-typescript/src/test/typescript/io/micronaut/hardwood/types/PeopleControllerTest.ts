import { HttpClient } from "java:io.micronaut.http.client";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";

@MicronautTest
export class PeopleControllerTest {

    @Inject @Client("/") private client!: HttpClient;

    @Test
    async aRouteReadsAndWritesFilesOnAThreadThatMayBlock(): Promise<void> {
        Assertions.assertEquals("Ada,Grace on a virtual thread", await this.client.retrieve("/people/names"));
    }
}
