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
import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeClassInitialization;
import org.graalvm.nativeimage.hosted.RuntimeJNIAccess;
import org.graalvm.nativeimage.hosted.RuntimeReflection;
import org.graalvm.nativeimage.hosted.RuntimeResourceAccess;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Registers Hardwood's optional compression codec libraries for GraalVM native-image builds when they
 * are present on the image classpath.
 *
 * <p>Hardwood probes codecs reflectively via {@code Class.forName} in {@code CodecLibraries}, and the
 * codec libraries load bundled native binaries or implementation classes at runtime.</p>
 */
@Internal
public final class HardwoodFeature implements Feature {

    private static final String[] LZ4_IMPLEMENTATIONS = {
        "net.jpountz.lz4.LZ4JavaUnsafeCompressor",
        "net.jpountz.lz4.LZ4JavaUnsafeFastDecompressor",
        "net.jpountz.lz4.LZ4JavaUnsafeSafeDecompressor",
        "net.jpountz.lz4.LZ4HCJavaUnsafeCompressor",
        "net.jpountz.lz4.LZ4JavaSafeCompressor",
        "net.jpountz.lz4.LZ4JavaSafeFastDecompressor",
        "net.jpountz.lz4.LZ4JavaSafeSafeDecompressor",
        "net.jpountz.lz4.LZ4HCJavaSafeCompressor",
        "net.jpountz.lz4.LZ4JNICompressor",
        "net.jpountz.lz4.LZ4JNIFastDecompressor",
        "net.jpountz.lz4.LZ4JNISafeDecompressor",
        "net.jpountz.lz4.LZ4HCJNICompressor",
        "net.jpountz.lz4.LZ4JNIFastResetCompressor",
        "net.jpountz.lz4.LZ4JNIHCFastResetCompressor",
        "net.jpountz.lz4.LZ4JNI"
    };

    @Override
    public String getDescription() {
        return "Registers optional Hardwood Parquet compression codecs for GraalVM native image";
    }

    @Override
    public void beforeAnalysis(BeforeAnalysisAccess access) {
        registerZstd(access);
        registerSnappy(access);
        registerLz4(access);
        registerBrotli(access);
    }

    private static void registerZstd(BeforeAnalysisAccess access) {
        Class<?> zstd = access.findClassByName("com.github.luben.zstd.Zstd");
        if (zstd == null) {
            return;
        }
        RuntimeReflection.register(zstd);
        initializeAtRunTime(access, "com.github.luben.zstd.util.Native", "com.github.luben.zstd.Zstd");
        registerNativeLibResources(zstd);
        Class<?> exception = access.findClassByName("com.github.luben.zstd.ZstdException");
        if (exception != null) {
            RuntimeJNIAccess.register(exception);
            RuntimeJNIAccess.register(exception.getDeclaredConstructors());
        }
        RuntimeJNIAccess.register(zstd);
    }

    private static void registerSnappy(BeforeAnalysisAccess access) {
        Class<?> snappy = access.findClassByName("org.xerial.snappy.Snappy");
        if (snappy == null) {
            return;
        }
        RuntimeReflection.register(snappy);
        initializeAtRunTime(access, "org.xerial.snappy.Snappy", "org.xerial.snappy.SnappyLoader", "org.xerial.snappy.OSInfo");
        registerNativeLibResources(snappy);
        Class<?> snappyNative = access.findClassByName("org.xerial.snappy.SnappyNative");
        if (snappyNative != null) {
            RuntimeReflection.register(snappyNative);
            RuntimeReflection.register(snappyNative.getDeclaredConstructors());
            RuntimeReflection.register(snappyNative.getDeclaredMethods());
            RuntimeJNIAccess.register(snappyNative);
            RuntimeJNIAccess.register(snappyNative.getDeclaredConstructors());
            RuntimeJNIAccess.register(snappyNative.getDeclaredMethods());
        }
        registerForJni(access, "org.xerial.snappy.SnappyError");
        registerForJni(access, "org.xerial.snappy.SnappyErrorCode");
    }

    private static void registerLz4(BeforeAnalysisAccess access) {
        Class<?> lz4Factory = access.findClassByName("net.jpountz.lz4.LZ4Factory");
        if (lz4Factory == null) {
            return;
        }
        RuntimeReflection.register(lz4Factory);
        for (String name : LZ4_IMPLEMENTATIONS) {
            Class<?> impl = access.findClassByName(name);
            if (impl != null) {
                RuntimeReflection.register(impl);
                RuntimeReflection.register(impl.getDeclaredConstructors());
                RuntimeReflection.register(impl.getDeclaredFields());
            }
        }
        Class<?> lz4Native = access.findClassByName("net.jpountz.util.Native");
        if (lz4Native != null) {
            RuntimeClassInitialization.initializeAtRunTime(lz4Native);
            registerNativeLibResources(lz4Factory);
        }
    }

    private static void registerBrotli(BeforeAnalysisAccess access) {
        Class<?> brotli = access.findClassByName("com.aayushatharva.brotli4j.Brotli4jLoader");
        if (brotli == null) {
            return;
        }
        RuntimeReflection.register(brotli);
        initializeAtRunTime(access, "com.aayushatharva.brotli4j.Brotli4jLoader", "dev.hardwood.internal.compression.BrotliLoader");
    }

    private static void initializeAtRunTime(BeforeAnalysisAccess access, String... classNames) {
        for (String name : classNames) {
            Class<?> type = access.findClassByName(name);
            if (type != null) {
                RuntimeClassInitialization.initializeAtRunTime(type);
            }
        }
    }

    private static void registerForJni(BeforeAnalysisAccess access, String className) {
        Class<?> type = access.findClassByName(className);
        if (type != null) {
            RuntimeJNIAccess.register(type);
            RuntimeJNIAccess.register(type.getDeclaredConstructors());
        }
    }

    private static void registerNativeLibResources(Class<?> anchor) {
        CodeSource codeSource = anchor.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            return;
        }
        URL location = codeSource.getLocation();
        if (location == null || !"file".equals(location.getProtocol())) {
            return;
        }
        Path path;
        try {
            path = Path.of(location.toURI());
        } catch (URISyntaxException e) {
            return;
        }
        if (!Files.isRegularFile(path)) {
            return;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String ext = libraryExtension(os);
        Module module = anchor.getModule();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!entry.isDirectory() && name.endsWith(ext) && matchesOs(name.toLowerCase(Locale.ROOT), os)) {
                    RuntimeResourceAccess.addResource(module, name);
                }
            }
        } catch (IOException ignored) {
            // Leave resource registration best-effort if the jar cannot be inspected
        }
    }

    private static String libraryExtension(String os) {
        if (isMac(os)) {
            return ".dylib";
        }
        return os.contains("win") ? ".dll" : ".so";
    }

    private static boolean isMac(String lowerName) {
        return lowerName.contains("mac") || lowerName.contains("darwin");
    }

    private static boolean matchesOs(String lowerEntryName, String os) {
        if (isMac(os)) {
            return isMac(lowerEntryName) || lowerEntryName.contains("osx");
        }
        if (os.contains("win")) {
            return lowerEntryName.contains("win");
        }
        if (os.contains("linux")) {
            return lowerEntryName.contains("linux");
        }
        return true;
    }
}
