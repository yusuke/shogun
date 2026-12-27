package shogun;

import shogun.sdk.SDK;
import shogun.sdk.SDKLauncher;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class TestEnvironment {
    private static final Path ROOT = Paths.get("target", "shogun-test-environment").toAbsolutePath().normalize();
    private static final Path SDKMAN_DIR = ROOT.resolve("sdkman");
    private static final Path JDK_ROOTS = ROOT.resolve("jdk-roots");

    private TestEnvironment() {
    }

    public static void initialize() {
        try {
            String sourceSDKMANDir = System.getenv("SDKMAN_DIR");
            if (sourceSDKMANDir == null || sourceSDKMANDir.isEmpty()) {
                sourceSDKMANDir = SDKLauncher.exec("source ~/.bash_profile>/dev/null 2>&1;echo $SDKMAN_DIR").trim();
            }
            Path source = sourceSDKMANDir.isEmpty() ? null : Paths.get(sourceSDKMANDir);
            if (source != null) {
                source = source.toAbsolutePath().normalize();
                if (source.startsWith(ROOT)) {
                    source = null;
                }
            }
            deleteTree(ROOT);
            Files.createDirectories(SDKMAN_DIR);
            if (source != null && Files.exists(source.resolve("bin/sdkman-init.sh"))) {
                for (String directory : new String[]{"bin", "src", "libexec", "etc", "var", "ext", "contrib"}) {
                    Path sourceDirectory = source.resolve(directory);
                    if (Files.exists(sourceDirectory)) {
                        copyTree(sourceDirectory, SDKMAN_DIR.resolve(directory));
                    }
                }
            }
            System.setProperty("shogun.sdkman.dir", SDKMAN_DIR.toString());
            if (!Files.exists(SDKMAN_DIR.resolve("bin/sdkman-init.sh"))) {
                new SDK().install();
            }
            Files.createDirectories(SDKMAN_DIR.resolve("candidates/java"));
            Files.createDirectories(SDKMAN_DIR.resolve("archives"));
            Files.createDirectories(SDKMAN_DIR.resolve("tmp"));
            Files.createDirectories(SDKMAN_DIR.resolve("ext"));
            Files.createDirectories(SDKMAN_DIR.resolve("contrib/completion/bash"));

            List<Path> scanDirs = new ArrayList<>();
            for (String directory : new String[]{"home", "java-vms", "downloads"}) {
                Path scanDirectory = JDK_ROOTS.resolve(directory);
                Files.createDirectories(scanDirectory);
                scanDirs.add(scanDirectory);
            }
            System.setProperty("shogun.jdk.scan.dirs", scanDirs.stream()
                    .map(Path::toString)
                    .collect(Collectors.joining(java.io.File.pathSeparator)));

            Path dummyJDK = ROOT.resolve("dummy-local-jdk");
            Path dummyJava = dummyJDK.resolve("bin/java");
            Files.createDirectories(dummyJava.getParent());
            Files.write(dummyJava, Stream.of("#!/bin/sh", "exit 0").collect(Collectors.toList()));
            //noinspection ResultOfMethodCallIgnored
            dummyJava.toFile().setExecutable(true);
            Files.createSymbolicLink(SDKMAN_DIR.resolve("candidates/java/shogun-test-java"), dummyJDK);

        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize isolated test environment", e);
        }
    }

    public static Path getRoot() {
        return ROOT;
    }

    public static List<Path> getJdkScanDirs() {
        List<Path> scanDirs = new ArrayList<>();
        for (String directory : new String[]{"home", "java-vms", "downloads"}) {
            scanDirs.add(JDK_ROOTS.resolve(directory));
        }
        return scanDirs;
    }

    private static void copyTree(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                Files.createDirectories(target.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Path targetFile = target.resolve(source.relativize(file));
                if (Files.isSymbolicLink(file)) {
                    Files.createSymbolicLink(targetFile, Files.readSymbolicLink(file));
                } else {
                    Files.copy(file, targetFile, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(path)) {
            for (Path entry : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                Files.delete(entry);
            }
        }
    }
}
