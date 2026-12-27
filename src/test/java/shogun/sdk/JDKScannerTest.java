package shogun.sdk;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import shogun.TestEnvironment;
import shogun.logging.LoggerFactory;

import java.io.File;
import java.nio.file.Paths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class JDKScannerTest {
    private final static Logger logger = LoggerFactory.getLogger();

    @BeforeAll
    static void before() {
        TestEnvironment.initialize();
    }

    @Test
    @Tag("integration")
    void scan() throws IOException {
        String vendor = "AdoptOpenJDK";
        String[] versions = {
                "99.0.2-adpt", "99.0.3-adpt", "99.0.4-adpt"};
        File[] files = TestEnvironment.getJdkScanDirs().stream().map(Path::toFile).toArray(File[]::new);
        deleteSymbolicLinks(versions);

        List<NotRegisteredVersion> before = JDKScanner.scan();
        assertNotNull(before);
        SDK sdk = new SDK();
        List<Path> dummyJDKs = new ArrayList<>();
        try {
            for (int i = 0; i < files.length; i++) {
                File file = files[i];
                Path dummyJDK = createDummyJDK(file, vendor, versions[i]);
                dummyJDKs.add(dummyJDK);
                logger.debug("created:" + dummyJDK.toFile().getAbsolutePath());
            }

            List<NotRegisteredVersion> scan = JDKScanner.scan();
            assertEquals(before.size() + 3, scan.size());

            assertTrue(0 < scan.size());
            for (NotRegisteredVersion notRegisteredVersion : scan) {
                logger.debug("found:" + notRegisteredVersion.getPath());
            }
            for (String version : versions) {
                Optional<NotRegisteredVersion> first = scan.stream().filter(e -> e.getIdentifier().equals(version)).findFirst();
                assertTrue(first.isPresent());
                NotRegisteredVersion jdkToRegister = first.get();
                sdk.install(jdkToRegister);
            }
            List<NotRegisteredVersion> scan2 = JDKScanner.scan();
            assertEquals(scan.size() - 3, scan2.size());
        } finally {
            logger.debug("cleaning up");
            for (String version : versions) {
                sdk.uninstall("java", version);
            }
            deleteSymbolicLinks(versions);
            for (Path dummyJDK : dummyJDKs) {
                //noinspection ResultOfMethodCallIgnored
                Files.walk(dummyJDK)
                        .sorted(Comparator.reverseOrder())
                        .map(Path::toFile)
                        .forEach(File::delete);
            }

        }
    }

    private void deleteSymbolicLinks(String[] versions) throws IOException {
        File[] registeredJavaVersions = Paths.get(SDK.getSDK_MAN_DIR(), "candidates", "java").toFile().listFiles();
        // remove previously registered dummy versions
        if (registeredJavaVersions != null) {
            for (File registeredJavaVersion : registeredJavaVersions) {
                for (String version : versions) {
                    if (registeredJavaVersion.getName().equals(version)) {
                        Files.delete(registeredJavaVersion.toPath());
                    }
                }
            }
        }
    }

    @NotNull
    private static Path createDummyJDK(File file, String dummyVendor, String version) throws IOException {
        long time = System.currentTimeMillis();
        Path dummyJDKHome = file.toPath().resolve("shogun_dummyJDK" + time);
        Path bin = dummyJDKHome.resolve("Contents/Home/bin");
        Path dummyJava = bin.resolve("java");
        List<String> strings = Arrays.asList("#!/bin/sh",
                "echo openjdk version \\\"11.0.3\\\" 2019-04-16",
                String.format("echo OpenJDK Runtime Environment %s \\(build %s\\)", dummyVendor, version),
                String.format("echo OpenJDK 64-Bit Server VM %s \\(build %s, mixed mode\\)", dummyVendor, version));
        if (bin.toFile().mkdirs()) {
            Files.write(dummyJava, strings);
        } else {
            logger.debug("failed" + bin.toFile());
        }
        //noinspection ResultOfMethodCallIgnored
        dummyJava.toFile().setExecutable(true);
        return dummyJDKHome;
    }


    @Test
    void stringToVersion() {
        assertAll(() -> {
                    String v = "java version \"1.6.0_65\"\n" +
                            "Java(TM) SE Runtime Environment (build 1.6.0_65-b14-468)\n" +
                            "Java HotSpot(TM) 64-Bit Server VM (build 20.65-b04-468, mixed mode)\n";
                    assertEquals("1.6.0_65", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // OpenJDK 14 - jpackage
                    String v = "openjdk version \"14-jpackage\" 2020-03-17\n" +
                            "OpenJDK Runtime Environment (build 14-jpackage+1-8)\n" +
                            "OpenJDK 64-Bit Server VM (build 14-jpackage+1-8, mixed mode, sharing)\n";
                    assertEquals("14-open", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // Liberica
                    String v = "openjdk version \"11.0.3-BellSoft\" 2019-04-16\n" +
                            "LibericaJDK Runtime Environment (build 11.0.3-BellSoft+12)\n" +
                            "LibericaJDK 64-Bit Server VM (build 11.0.3-BellSoft+12, mixed mode)";
                    assertEquals("11.0.3-librca", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // AdoptOpenJDK
                    String v = "openjdk version \"11.0.3\" 2019-04-16\n" +
                            "OpenJDK Runtime Environment AdoptOpenJDK (build 11.0.3+7)\n" +
                            "OpenJDK 64-Bit Server VM AdoptOpenJDK (build 11.0.3+7, mixed mode)";
                    assertEquals("11.0.3-adpt", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // Zulu 11
                    String v = "openjdk version \"11.0.3\" 2019-04-16 LTS\n" +
                            "OpenJDK Runtime Environment Zulu11.31+11-CA (build 11.0.3+7-LTS)\n" +
                            "OpenJDK 64-Bit Server VM Zulu11.31+11-CA (build 11.0.3+7-LTS, mixed mode)";
                    assertEquals("11.0.3-zulu", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // SAP 12
                    String v = "openjdk version \"12.0.1\" 2019-04-17\n" +
                            "OpenJDK Runtime Environment (build 12.0.1+12-sapmachine)\n" +
                            "OpenJDK 64-Bit Server VM (build 12.0.1+12-sapmachine, mixed mode, sharing)";
                    assertEquals("12.0.1-sapmchn", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // Corretto 8
                    String v = "openjdk version \"1.8.0_212\"\n" +
                            "OpenJDK Runtime Environment Corretto-8.212.04.1 (build 1.8.0_212-b04)\n" +
                            "OpenJDK 64-Bit Server VM Corretto-8.212.04.1 (build 25.212-b04, mixed mode)";
                    assertEquals("1.8.0_212-amzn", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // OTN 1.8
                    String v = "java version \"1.8.0_211\"\n" +
                            "Java(TM) SE Runtime Environment (build 1.8.0_211-b12)\n" +
                            "Java HotSpot(TM) 64-Bit Server VM (build 25.211-b12, mixed mode)";
                    assertEquals("1.8.0_211", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // Graal CE 19.1.0
                    String v = "openjdk version \"1.8.0_212\"\n" +
                            "OpenJDK Runtime Environment (build 1.8.0_212-20190523183630.graal2.jdk8u-src-tar-gz-b03)\n" +
                            "OpenJDK 64-Bit GraalVM CE 19.1.0 (build 25.212-b03-jvmci-20-b04, mixed mode)";
                    assertEquals("19.1.0-grl", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // Graal EE 19.1.0
                    String v = "java version \"1.8.0_212\"\n" +
                            "Java(TM) SE Runtime Environment (build 1.8.0_212-b31)\n" +
                            "Java HotSpot(TM) 64-Bit GraalVM EE 19.1.0 (build 25.212-b31-jvmci-20-b04, mixed mode)";
                    assertEquals("19.1.0-grl", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                },
                () -> {
                    // OpenJDK 14 ea
                    String v = "openjdk version \"14-ea\" 2020-03-17\n" +
                            "OpenJDK Runtime Environment (build 14-ea+5-129)\n" +
                            "OpenJDK 64-Bit Server VM (build 14-ea+5-129, mixed mode, sharing)";
                    assertEquals("14-open", JDKScanner.stringToVersion(v, new File("dumy")).getIdentifier());
                }
        );

    }
}