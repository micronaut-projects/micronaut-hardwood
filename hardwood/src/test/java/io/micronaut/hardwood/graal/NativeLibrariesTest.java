package io.micronaut.hardwood.graal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    }

    @Test
    void theLibraryOfBrotliIsNamedAfterThePlatform() {
        assertEquals("lib/linux-x86_64/libbrotli.so", NativeLibraries.of("Linux", "amd64").brotli());
        assertEquals("lib/linux-aarch64/libbrotli.so", NativeLibraries.of("Linux", "aarch64").brotli());
        assertEquals("lib/osx-x86_64/libbrotli.dylib", NativeLibraries.of("Mac OS X", "x86_64").brotli());
        assertEquals("lib/osx-aarch64/libbrotli.dylib", NativeLibraries.of("Mac OS X", "aarch64").brotli());
        assertEquals("lib/windows-x86_64/brotli.dll", NativeLibraries.of("Windows 11", "amd64").brotli());
    }

    private static void assertExists(String name) {
        assertNotNull(NativeLibrariesTest.class.getClassLoader().getResource(name), name);
    }
}
