/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.hardwood.graal;

import io.micronaut.core.annotation.Internal;

/**
 * The names under which the codecs look for their native library on the class path. They have one for each
 * platform, and an image only needs that of its own.
 *
 * @param os   The operating system
 * @param arch The architecture, as in the system property {@code os.arch}
 */
@Internal
record NativeLibraries(Os os, String arch) {

    /**
     * @param osName The system property {@code os.name}
     * @param osArch The system property {@code os.arch}
     * @return The names for the platform
     */
    static NativeLibraries of(String osName, String osArch) {
        Os os = Os.LINUX;
        if (osName.startsWith(Os.MAC.name)) {
            os = Os.MAC;
        } else if (osName.startsWith(Os.WINDOWS.name)) {
            os = Os.WINDOWS;
        }
        return new NativeLibraries(os, osArch);
    }

    /**
     * @param version The version of zstd-jni, which is part of the name
     * @return The library of zstd-jni
     */
    String zstd(String version) {
        return (os == Os.WINDOWS ? "win" : os.directory) + "/" + arch + "/libzstd-jni-" + version + os.extension;
    }

    /**
     * @return The library of snappy-java, whose own metadata includes it only in recent versions
     */
    String snappy() {
        return "org/xerial/snappy/native/" + os.name + "/" + commonArch() + "/" + os.prefix + "snappyjava" + os.extension;
    }

    /**
     * @return The library of lz4-java
     */
    String lz4() {
        return "net/jpountz/util/" + os.directory + "/" + arch + "/liblz4-java" + os.extension;
    }

    /**
     * @return The library of Brotli4j, which has an artifact for each platform
     */
    String brotli() {
        return "lib/" + (os == Os.MAC ? "osx" : os.directory) + "-" + commonArch() + "/" + os.prefix + "brotli" + os.extension;
    }

    /**
     * On macOS the property is the name that some codecs use on all systems.
     */
    private String commonArch() {
        return "amd64".equals(arch) ? "x86_64" : arch;
    }

    /**
     * An operating system that images are built for.
     */
    enum Os {
        LINUX("Linux", "linux", "lib", ".so"),
        MAC("Mac", "darwin", "lib", ".dylib"),
        WINDOWS("Windows", "windows", "", ".dll");

        private final String name;
        private final String directory;
        private final String prefix;
        private final String extension;

        Os(String name, String directory, String prefix, String extension) {
            this.name = name;
            this.directory = directory;
            this.prefix = prefix;
            this.extension = extension;
        }
    }
}
