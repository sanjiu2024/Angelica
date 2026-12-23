package com.gtnewhorizons.angelica;

import com.gtnewhorizons.angelica.utils.AngelicaJar;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Loads Angelica classes on the main thread before chunk builders, particle threads or
 * world cleanup threads can first touch them. The Minecraft/Forge class transformer is not
 * reliably safe to invoke concurrently from worker threads; lazily loading these classes there
 * caused NoClassDefFoundError -> rendering/crash loops.
 */
public final class AngelicaClassPreloader {
    private static final Logger LOG = LogManager.getLogger("Angelica-Preloader");

    private static final String[] CRITICAL_CLASSES = {
        "com.gtnewhorizons.angelica.glsm.ffp.WeatherQuadMesh",
        "com.gtnewhorizons.angelica.rendering.particles.ParticleQuadDecoder",
        "com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer",
        "com.gtnewhorizons.angelica.rendering.celeritas.SmoothBiomeColorCache",
        "com.gtnewhorizons.angelica.rendering.celeritas.BiomeVertexBlender",
        "com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer",
        "com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuilderMeshingTask"
    };

    private AngelicaClassPreloader() {}

    public static void preload() {
        try {
            final Path jar = AngelicaJar.location();
            final List<String> names = new ArrayList<>();
            if (jar != null && Files.isRegularFile(jar)) {
                scanJar(jar, names);
            } else {
                scanClasspath(names);
            }
            int loaded = 0;
            for (String name : names) {
                try {
                    Class.forName(name, false, AngelicaClassPreloader.class.getClassLoader());
                    loaded++;
                } catch (ClassNotFoundException | LinkageError | RuntimeException e) {
                    LOG.debug("Angelica preload skip {}: {}", name, e.toString());
                }
            }
            for (String critical : CRITICAL_CLASSES) {
                if (names.contains(critical)) continue;
                try {
                    Class.forName(critical, false, AngelicaClassPreloader.class.getClassLoader());
                    loaded++;
                } catch (ClassNotFoundException | LinkageError | RuntimeException e) {
                    LOG.warn("Angelica critical class preload failed: {}", critical, e);
                }
            }
            LOG.info("Angelica class preload complete: {}/{} classes (critical forced)", loaded, names.size());
        } catch (Exception e) {
            LOG.warn("Angelica class preload failed; worker-thread lazy loads may still race", e);
        }
    }

    private static void scanJar(Path jar, List<String> names) throws IOException {
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            final Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                final JarEntry entry = entries.nextElement();
                final String path = entry.getName();
                if (!path.startsWith("com/gtnewhorizons/angelica/") || !path.endsWith(".class")) continue;
                if (path.contains("$") || path.equals("module-info.class")) continue;
                names.add(path.substring(0, path.length() - ".class".length()).replace('/', '.'));
            }
        }
    }

    private static void scanClasspath(List<String> names) throws IOException, URISyntaxException {
        final Set<String> roots = new HashSet<>();
        final Enumeration<URL> resources = AngelicaClassPreloader.class.getClassLoader().getResources("com/gtnewhorizons/angelica/");
        while (resources.hasMoreElements()) roots.add(resources.nextElement().toString());
        for (String root : roots) {
            if (root.startsWith("jar:file:")) {
                final int sep = root.indexOf("!/com/gtnewhorizons/angelica/");
                if (sep >= 0) {
                    final Path jarPath = Paths.get(java.net.URI.create(root.substring(0, sep)));
                    scanJar(jarPath, names);
                }
            } else if (root.startsWith("file:")) {
                final Path rootPath = Paths.get(java.net.URI.create(root));
                if (!Files.isDirectory(rootPath)) continue;
                Files.walk(rootPath)
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".class"))
                    .filter(p -> !p.getFileName().toString().contains("$"))
                    .forEach(p -> names.add(p.toString().replace(File.separatorChar, '/')
                        .replaceFirst("^.*/com/gtnewhorizons/angelica/", "com/gtnewhorizons/angelica/")
                        .replace("/", ".")
                        .replace(".class", "")));
            }
        }
    }
}
