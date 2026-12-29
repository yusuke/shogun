package shogun.task;

import io.github.rygel.sparkle4j.Sparkle4jInstance;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Base64;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class SparkleUpdateConfigurationTest {
    private static final String PUBLIC_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void missingSettingsDisableUpdates() {
        assertAll(
                () -> assertTrue(SparkleUpdateConfiguration.from(new Properties(), "2.0.0").isEmpty()),
                () -> assertTrue(configuration("", PUBLIC_KEY).isEmpty()),
                () -> assertTrue(configuration("https://updates.example.com/appcast.xml", "").isEmpty())
        );
    }

    @Test
    void rejectsNonHttpsAndMalformedAppcastUrls() {
        assertAll(
                () -> assertTrue(configuration("http://updates.example.com/appcast.xml", PUBLIC_KEY).isEmpty()),
                () -> assertTrue(configuration("https:///appcast.xml", PUBLIC_KEY).isEmpty()),
                () -> assertTrue(configuration("https://user@updates.example.com/appcast.xml", PUBLIC_KEY).isEmpty()),
                () -> assertTrue(configuration("https://updates.example.com/appcast.xml#feed", PUBLIC_KEY).isEmpty())
        );
    }

    @Test
    void rejectsMalformedEd25519Keys() {
        assertAll(
                () -> assertTrue(configuration("https://updates.example.com/appcast.xml", "not-base64!").isEmpty()),
                () -> assertTrue(configuration("https://updates.example.com/appcast.xml",
                        Base64.getEncoder().encodeToString(new byte[31])).isEmpty())
        );
    }

    @Test
    void createsSparkle4jUpdaterWithoutFetchingTheAppcast() {
        SparkleUpdateConfiguration configuration = configuration(
                "https://updates.example.com/appcast.xml", PUBLIC_KEY).orElseThrow();
        Sparkle4jInstance updater = configuration.createUpdater(null);
        try {
            assertNotNull(updater);
        } finally {
            updater.close();
        }
    }

    @Test
    void createsSparkle4jUpdaterWithNativeAppBundlePath() {
        SparkleUpdateConfiguration configuration = configuration(
                "https://updates.example.com/appcast.xml", PUBLIC_KEY).orElseThrow();
        Sparkle4jInstance updater = configuration.createUpdater(null, Path.of("/Applications/Shogun.app"));
        try {
            assertNotNull(updater);
        } finally {
            updater.close();
        }
    }

    private static Optional<SparkleUpdateConfiguration> configuration(String appcastUrl, String publicKey) {
        Properties properties = new Properties();
        properties.setProperty("appcastUrl", appcastUrl);
        properties.setProperty("publicKey", publicKey);
        return SparkleUpdateConfiguration.from(properties, "2.0.0");
    }
}
