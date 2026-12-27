package shogun.sdk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SDKCacheTest {
    private static final long CACHE_MAX_AGE_MILLIS = 24 * 60 * 60 * 1000L;

    @TempDir
    Path tempDir;

    @Test
    void roundTripsParsedListsAndSeparatesSDKManEnvironments() throws IOException {
        String previousSDKManDir = System.getProperty("shogun.sdkman.dir");
        String previousCacheDir = System.getProperty("shogun.cache.dir");
        try {
            Path sdkManDir = tempDir.resolve("sdkman");
            Files.createDirectories(sdkManDir.resolve("var"));
            Files.writeString(sdkManDir.resolve("var/version"), "5.23.0");
            Files.createDirectories(sdkManDir.resolve("candidates/java/21.0.2-tem"));
            System.setProperty("shogun.sdkman.dir", sdkManDir.toString());
            System.setProperty("shogun.cache.dir", tempDir.resolve("cache").toString());

            SDKCache cache = new SDKCache();
            JavaVersion javaVersion = new JavaVersion("java", "Temurin", false, "21.0.2", "tem", "", "21.0.2-tem");
            Version mavenVersion = new Version("maven", false, "3.9.9", "");
            cache.saveCandidates(List.of("java", "maven"));
            cache.saveVersions("java", List.of(javaVersion));
            cache.saveVersions("maven", List.of(mavenVersion));
            cache.saveSDKStatus("SDKMAN 5.23.0", true, false);

            SDKCache.Snapshot restored = new SDKCache().load();
            assertEquals(List.of("java", "maven"), restored.candidates());
            assertEquals("SDKMAN 5.23.0", restored.sdkVersion());
            assertTrue(restored.offline());
            assertFalse(restored.updateAvailable());
            JavaVersion restoredJavaVersion = (JavaVersion) restored.versions().get("java").get(0);
            assertEquals("Temurin", restoredJavaVersion.getVendor());
            assertEquals("21.0.2-tem", restoredJavaVersion.getIdentifier());
            assertTrue(restoredJavaVersion.isInstalled());
            assertEquals("3.9.9", restored.versions().get("maven").get(0).toString());

            System.setProperty("shogun.sdkman.dir", tempDir.resolve("another-sdkman").toString());
            assertTrue(new SDKCache().load().candidates().isEmpty());
        } finally {
            restoreProperty("shogun.sdkman.dir", previousSDKManDir);
            restoreProperty("shogun.cache.dir", previousCacheDir);
        }
    }

    @Test
    void ignoresCorruptedCache() throws IOException {
        String previousSDKManDir = System.getProperty("shogun.sdkman.dir");
        String previousCacheDir = System.getProperty("shogun.cache.dir");
        try {
            System.setProperty("shogun.sdkman.dir", tempDir.resolve("sdkman").toString());
            System.setProperty("shogun.cache.dir", tempDir.resolve("cache").toString());
            SDKCache cache = new SDKCache();
            Files.createDirectories(cache.cacheFile().getParent());
            Files.writeString(cache.cacheFile(), "corrupted");

            assertTrue(cache.load().candidates().isEmpty());
        } finally {
            restoreProperty("shogun.sdkman.dir", previousSDKManDir);
            restoreProperty("shogun.cache.dir", previousCacheDir);
        }
    }

    @Test
    void identifiesEmptyAndPartiallyRestorableSnapshots() {
        SDKCache.Snapshot empty = new SDKCache.Snapshot(List.of(), java.util.Map.of(), "", false, false, 0);
        SDKCache.Snapshot cachedStatus = new SDKCache.Snapshot(List.of(), java.util.Map.of(), "SDKMAN 5.23.0", false, false, 1);
        SDKCache.Snapshot emptyVersionList = new SDKCache.Snapshot(List.of(), java.util.Map.of("java", List.of()), "", false, false, 1);
        SDKCache.Snapshot cachedCandidateVersions = new SDKCache.Snapshot(List.of(),
                java.util.Map.of("java", List.of(new Version("java", false, "21.0.2", ""))), "", false, false, 1);

        assertFalse(empty.hasCachedData());
        assertFalse(emptyVersionList.hasCachedData());
        assertTrue(cachedStatus.hasCachedData());
        assertTrue(cachedCandidateVersions.hasCachedData());
    }

    @Test
    void acceptsCompleteCacheUpTo24HoursAndRejectsOlderOrFutureCache() {
        long updatedAt = 1_000_000L;
        SDKCache.Snapshot snapshot = completeSnapshot(updatedAt);

        assertAll(
                () -> assertTrue(snapshot.isFresh(updatedAt)),
                () -> assertTrue(snapshot.isFresh(updatedAt + CACHE_MAX_AGE_MILLIS)),
                () -> assertFalse(snapshot.isFresh(updatedAt + CACHE_MAX_AGE_MILLIS + 1)),
                () -> assertFalse(snapshot.isFresh(updatedAt - 1)),
                () -> assertFalse(completeSnapshot(Long.MIN_VALUE).isFresh(Long.MAX_VALUE))
        );
    }

    @Test
    void acceptsRecentlyUpdatedPartialCache() {
        long updatedAt = 1_000_000L;
        SDKCache.Snapshot missingStatus = new SDKCache.Snapshot(List.of("java"),
                java.util.Map.of("java", List.of()), "", false, false, updatedAt);
        SDKCache.Snapshot missingCandidateVersions = new SDKCache.Snapshot(List.of("java"),
                java.util.Map.of(), "SDKMAN 5.23.0", false, false, updatedAt);
        SDKCache.Snapshot missingOneCandidatesVersions = new SDKCache.Snapshot(List.of("java", "maven"),
                java.util.Map.of("java", List.of()), "SDKMAN 5.23.0", false, false, updatedAt);
        SDKCache.Snapshot missingCandidates = new SDKCache.Snapshot(List.of(), java.util.Map.of(),
                "SDKMAN 5.23.0", false, false, updatedAt);
        SDKCache.Snapshot empty = new SDKCache.Snapshot(List.of(), java.util.Map.of(), "", false, false, updatedAt);

        assertAll(
                () -> assertTrue(missingStatus.isFresh(updatedAt)),
                () -> assertTrue(missingCandidateVersions.isFresh(updatedAt)),
                () -> assertTrue(missingOneCandidatesVersions.isFresh(updatedAt)),
                () -> assertTrue(missingCandidates.isFresh(updatedAt)),
                () -> assertFalse(empty.isFresh(updatedAt))
        );
    }

    private static SDKCache.Snapshot completeSnapshot(long updatedAt) {
        return new SDKCache.Snapshot(List.of("java", "maven"),
                java.util.Map.of("java", List.of(), "maven", List.of()),
                "SDKMAN 5.23.0", false, false, updatedAt);
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
