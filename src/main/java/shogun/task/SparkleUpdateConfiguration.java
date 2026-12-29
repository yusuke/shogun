package shogun.task;

import io.github.rygel.sparkle4j.Sparkle4j;
import io.github.rygel.sparkle4j.Sparkle4jBuilder;
import io.github.rygel.sparkle4j.Sparkle4jInstance;
import org.slf4j.Logger;
import shogun.logging.LoggerFactory;
import shogun.sdk.SDK;

import java.awt.Component;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;
import java.util.Properties;

final class SparkleUpdateConfiguration {
    private final static Logger logger = LoggerFactory.getLogger();
    private final String appcastUrl;
    private final String publicKey;
    private final String currentVersion;

    private SparkleUpdateConfiguration(String appcastUrl, String publicKey, String currentVersion) {
        this.appcastUrl = appcastUrl;
        this.publicKey = publicKey;
        this.currentVersion = currentVersion;
    }

    static Optional<SparkleUpdateConfiguration> load() {
        Properties properties = new Properties();
        try (InputStream input = SparkleUpdateConfiguration.class.getResourceAsStream("/update.properties")) {
            if (input == null) {
                return Optional.empty();
            }
            properties.load(input);
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("Could not read Sparkle4j update settings. Automatic updates are disabled.", e);
            return Optional.empty();
        }
        return from(properties, SDK.SHOGUN_VERSION);
    }

    static Optional<SparkleUpdateConfiguration> from(Properties properties, String currentVersion) {
        String appcastUrl = properties.getProperty("appcastUrl", "").trim();
        String publicKey = properties.getProperty("publicKey", "").trim();
        if (appcastUrl.isEmpty() && publicKey.isEmpty()) {
            return Optional.empty();
        }
        if (appcastUrl.isEmpty() || publicKey.isEmpty()) {
            logger.warn("Both sparkleAppcastUrl and sparklePublicKey are required. Automatic updates are disabled.");
            return Optional.empty();
        }

        try {
            URI appcast = URI.create(appcastUrl);
            if (!appcast.isAbsolute() || !"https".equalsIgnoreCase(appcast.getScheme())
                    || appcast.getHost() == null || appcast.getUserInfo() != null || appcast.getFragment() != null) {
                throw new IllegalArgumentException("Appcast URL must be an absolute HTTPS URL without user info or fragment.");
            }
            if (currentVersion == null || currentVersion.isBlank()) {
                throw new IllegalArgumentException("Current application version is required.");
            }
            byte[] key = Base64.getDecoder().decode(publicKey);
            if (key.length != 32) {
                KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(key));
            }
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            logger.warn("Invalid Sparkle4j update settings. Automatic updates are disabled.", e);
            return Optional.empty();
        }
        return Optional.of(new SparkleUpdateConfiguration(appcastUrl, publicKey, currentVersion));
    }

    Sparkle4jInstance createUpdater(Component parent) {
        return createBuilder(parent).build();
    }

    Sparkle4jInstance createUpdater(Component parent, Path appBundle) {
        return createBuilder(parent).macosAppPath(appBundle).build();
    }

    private Sparkle4jBuilder createBuilder(Component parent) {
        return Sparkle4j.builder()
                .appcastUrl(appcastUrl)
                .currentVersion(currentVersion)
                .publicKey(publicKey)
                .checkIntervalHours(0)
                .appName("Shogun")
                .parentComponent(parent);
    }
}
