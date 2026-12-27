package shogun.sdk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PartialCacheStartupTest {
    @TempDir
    Path tempDir;

    @Test
    void recentlySavedPartialCacheIsFreshEvenWhenACandidateListIsMissing() {
        String previousSDKManDir = System.getProperty("shogun.sdkman.dir");
        String previousCacheDir = System.getProperty("shogun.cache.dir");
        try {
            System.setProperty("shogun.sdkman.dir", tempDir.resolve("sdkman").toString());
            System.setProperty("shogun.cache.dir", tempDir.resolve("cache").toString());
            SDKCache cache = new SDKCache();
            cache.saveSDKStatus("SDKMAN 5.23.0", false, false);
            cache.saveCandidates(List.of("java", "maven"));
            cache.saveVersions("java", List.of(new Version("java", false, "25", "")));

            SDKCache.Snapshot snapshot = new SDKCache().load();
            assertTrue(snapshot.isFresh(System.currentTimeMillis()));
            assertTrue(snapshot.versions().containsKey("java"));
            org.junit.jupiter.api.Assertions.assertFalse(snapshot.versions().containsKey("maven"));
        } finally {
            restoreProperty("shogun.sdkman.dir", previousSDKManDir);
            restoreProperty("shogun.cache.dir", previousCacheDir);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
