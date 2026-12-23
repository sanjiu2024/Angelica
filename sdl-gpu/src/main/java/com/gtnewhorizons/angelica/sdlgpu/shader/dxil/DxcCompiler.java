package com.gtnewhorizons.angelica.sdlgpu.shader.dxil;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

/** Compiles native HLSL to DXIL with the standalone DirectXShaderCompiler. */
public final class DxcCompiler {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");
    private static final String[] PROFILES = {"vs_6_0", "ps_6_0", "cs_6_0"};
    private static final long TIMEOUT_SECONDS = 90L;

    private static volatile Path dxcPath;
    private static volatile boolean located;

    private DxcCompiler() {}

    public static boolean isAvailable() {
        return locate() != null;
    }

    public static String toolchainId() {
        final Path dxc = locate();
        return dxc == null ? "dxc-missing" : dxc.toAbsolutePath().toString();
    }

    public static ByteBuffer compile(String hlsl, String entry, String profile) {
        final Path dxc = locate();
        if (dxc == null) {
            throw new IllegalStateException("dxc.exe not found; set -Dangelica.dxc.path=<path to dxc.exe>");
        }
        final Path cacheDir = Paths.get(System.getProperty("angelica.nativeDx.cache", "angelica/native-dx-cache")).toAbsolutePath();
        final String key = sha256(hlsl + '\0' + entry + '\0' + profile);
        final Path cached = cacheDir.resolve(key + ".dxil");
        final byte[] bytes = readOrCompile(dxc, hlsl, entry, profile, cacheDir, cached);
        final ByteBuffer out = memAlloc(bytes.length);
        out.put(bytes).flip();
        return out;
    }

    private static byte[] readOrCompile(Path dxc, String hlsl, String entry, String profile, Path cacheDir, Path cached) {
        try {
            if (Files.isRegularFile(cached)) return Files.readAllBytes(cached);
            Files.createDirectories(cacheDir);
            final Path source = Files.createTempFile(cacheDir, "shader-", ".hlsl");
            final Path output = Files.createTempFile(cacheDir, "shader-", ".dxil");
            try {
                Files.writeString(source, hlsl, StandardCharsets.UTF_8);
                final List<String> cmd = new ArrayList<>();
                cmd.add(dxc.toAbsolutePath().toString());
                cmd.add("-nologo");
                cmd.add("-T");
                cmd.add(profile);
                cmd.add("-E");
                cmd.add(entry);
                cmd.add("-Fo");
                cmd.add(output.toAbsolutePath().toString());
                cmd.add(source.toAbsolutePath().toString());
                final Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                final String log = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    throw new IllegalStateException("dxc timed out after " + TIMEOUT_SECONDS + "s for " + profile);
                }
                if (process.exitValue() != 0) {
                    throw new IllegalStateException("dxc failed (" + process.exitValue() + ") for " + profile + ":\n" + log);
                }
                final byte[] bytes = Files.readAllBytes(output);
                if (bytes.length == 0) throw new IllegalStateException("dxc produced an empty DXIL blob for " + profile);
                Files.write(cached, bytes);
                LOG.info("Native DXIL compiled: {} entry={} bytes={}", profile, entry, bytes.length);
                return bytes;
            } finally {
                Files.deleteIfExists(source);
                Files.deleteIfExists(output);
            }
        } catch (IOException e) {
            throw new IllegalStateException("native DXIL cache I/O failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("native DXIL compile interrupted", e);
        }
    }

    private static Path locate() {
        if (located) return dxcPath;
        synchronized (DxcCompiler.class) {
            if (located) return dxcPath;
            final List<Path> candidates = new ArrayList<>();
            final String explicit = System.getProperty("angelica.dxc.path");
            if (explicit != null && !explicit.isBlank()) candidates.add(Paths.get(explicit));
            final Path bundled = bundledDxc();
            if (bundled != null) candidates.add(bundled);
            final String cwd = Paths.get("").toAbsolutePath().toString();
            candidates.add(Paths.get(cwd, "dxc", "bin", "x64", "dxc.exe"));
            candidates.add(Paths.get(cwd, "dxc", "x64", "dxc.exe"));
            candidates.add(Paths.get(cwd, "dxc", "dxc.exe"));
            candidates.add(Paths.get("D:/gtnh模组优化/dxc/bin/x64/dxc.exe"));
            for (Path candidate : candidates) {
                if (Files.isRegularFile(candidate)) {
                    dxcPath = candidate;
                    break;
                }
            }
            located = true;
            if (dxcPath == null) LOG.warn("Native DXIL requested but dxc.exe was not found; set -Dangelica.dxc.path");
            return dxcPath;
        }
    }

    private static Path bundledDxc() {
        try {
            if (DxcCompiler.class.getResource("/assets/angelica/dxc/dxc.exe") == null) return null;
            final Path dir = Paths.get(System.getProperty("angelica.nativeDx.cache", "angelica/native-dx-cache"), "dxc").toAbsolutePath();
            final Path exe = dir.resolve("dxc.exe");
            if (Files.isRegularFile(exe)) return exe;
            Files.createDirectories(dir);
            final String[] files = {"dxc.exe", "dxcompiler.dll", "dxil.dll", "LICENCE-MIT.txt", "LICENSE-LLVM.txt", "LICENSE-MS.txt"};
            for (String name : files) {
                try (InputStream in = DxcCompiler.class.getResourceAsStream("/assets/angelica/dxc/" + name)) {
                    if (in == null) continue;
                    Files.copy(in, dir.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            exe.toFile().setExecutable(true);
            return exe;
        } catch (IOException e) {
            LOG.warn("Failed to extract bundled dxc", e);
            return null;
        }
    }

    private static String sha256(String value) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

