package io.micronaut.hardwood.graal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class NativeLibrariesTest {

    @ParameterizedTest
    @CsvSource({
        "Linux, amd64",
        "Linux, aarch64",
        "Mac OS X, x86_64",
        "Mac OS X, aarch64",
        "Windows 11, amd64"
    })
    void theCodecsHaveTheLibraries(String osName, String osArch) throws ReflectiveOperationException {
        NativeLibraries libraries = NativeLibraries.of(osName, osArch);
        String zstdVersion = (String) Class.forName("com.github.luben.zstd.util.ZstdVersion").getField("VERSION").get(null);

        assertExists(libraries.zstd(zstdVersion));
        assertExists(libraries.snappy());
        assertExists(libraries.lz4());
        assertExists(libraries.brotli());
    }

    private static void assertExists(String name) {
        assertNotNull(NativeLibrariesTest.class.getClassLoader().getResource(name), name);
    }
}
