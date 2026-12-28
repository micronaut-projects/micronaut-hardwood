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
import org.jspecify.annotations.Nullable;

/**
 * Registers Hardwood's optional compression codec libraries for GraalVM native-image builds when they
 * are present on the image classpath.
 *
 * <p>Hardwood probes codecs reflectively via {@code Class.forName} in {@code CodecLibraries}, and the
 * codec libraries load bundled native binaries or implementation classes at runtime.</p>
 */
@Internal
public final class HardwoodFeature implements Feature {

    private static final NativeLibraries LIBRARIES = NativeLibraries.of(System.getProperty("os.name"), System.getProperty("os.arch"));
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
        Class<?> zstd = findCodec(access, "com.github.luben.zstd.Zstd");
        if (zstd == null) {
            return;
        }
        initializeAtRunTime(access, "com.github.luben.zstd.util.Native", "com.github.luben.zstd.Zstd");
        registerLibrary(zstd, LIBRARIES.zstd(zstdVersion(access)));
        Class<?> exception = access.findClassByName("com.github.luben.zstd.ZstdException");
        if (exception != null) {
            RuntimeJNIAccess.register(exception);
            RuntimeJNIAccess.register(exception.getDeclaredConstructors());
        }
        RuntimeJNIAccess.register(zstd);
    }

    private static String zstdVersion(BeforeAnalysisAccess access) {
        try {
            return (String) access.findClassByName("com.github.luben.zstd.util.ZstdVersion").getField("VERSION").get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot find the version of zstd-jni", e);
        }
    }

    private static void registerSnappy(BeforeAnalysisAccess access) {
        Class<?> snappy = findCodec(access, "org.xerial.snappy.Snappy");
        if (snappy == null) {
            return;
        }
        initializeAtRunTime(access, "org.xerial.snappy.Snappy", "org.xerial.snappy.SnappyLoader", "org.xerial.snappy.OSInfo");
        registerLibrary(snappy, LIBRARIES.snappy());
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
        Class<?> lz4Factory = findCodec(access, "net.jpountz.lz4.LZ4Factory");
        if (lz4Factory == null) {
            return;
        }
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
            registerLibrary(lz4Factory, LIBRARIES.lz4());
            // The library looks for them when it is loaded, and lz4-java uses its Java implementation if that fails
            registerForJni(access, "java.lang.OutOfMemoryError");
            registerForJni(access, "java.lang.IllegalArgumentException");
            registerForJni(access, "java.lang.IllegalStateException");
        }
    }

    private static void registerBrotli(BeforeAnalysisAccess access) {
        Class<?> brotli = findCodec(access, "com.aayushatharva.brotli4j.Brotli4jLoader");
        if (brotli == null) {
            return;
        }
        initializeAtRunTime(access, "com.aayushatharva.brotli4j.Brotli4jLoader", "dev.hardwood.internal.compression.BrotliLoader");
        registerLibrary(brotli, LIBRARIES.brotli());
    }

    /**
     * Hardwood looks for the class of every codec, and only expects that a class is not found. In an image with
     * exact reachability metadata that is an error of another type, unless the name is registered.
     */
    private static @Nullable Class<?> findCodec(BeforeAnalysisAccess access, String className) {
        RuntimeReflection.registerClassLookup(className);
        return access.findClassByName(className);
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

    /**
     * By its name on the class path, so that it does not matter whether the codec is in a JAR. The other files that
     * the codecs look for are in {@code reachability-metadata.json}, which can also register that a file is missing.
     */
    private static void registerLibrary(Class<?> codec, String name) {
        RuntimeResourceAccess.addResource(codec.getModule(), name);
    }
}
