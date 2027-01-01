import { Files, Path } from "java:java.nio.file";

/** A path in a new directory. JUnit does not see `@TempDir`, because the annotations of parameters are not in the class. */
export function temporaryFile(name: string): Path {
    const directory = Files.createTempDirectory("hardwood");
    const file = directory.resolve(name);
    directory.toFile().deleteOnExit();
    file.toFile().deleteOnExit();
    return file;
}
