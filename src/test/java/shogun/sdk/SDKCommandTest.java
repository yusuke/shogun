package shogun.sdk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SDKCommandTest {
    @Test
    void runSDKInitializesSDKMANWithBash32CompatiblePathHelpers(@TempDir Path tempDir) throws IOException {
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.writeString(bin.resolve("sdkman-init.sh"), """
                candidate_name=java
                if [[ -n "$BASH_VERSION" ]]; then
                    candidate_name="${candidate_name^^}"
                else
                    candidate_name="$(printf '%s' "$candidate_name" | tr '[:lower:]' '[:upper:]')"
                fi
                sdk() {
                    printf '%s|%s\\n' "$candidate_name" "$*"
                }
                """);

        String oldSDKManDir = System.getProperty("shogun.sdkman.dir");
        try {
            System.setProperty("shogun.sdkman.dir", tempDir.toString());

            assertEquals("JAVA|uninstall --force java 17", SDK.runSDK("uninstall --force java 17"));
        } finally {
            if (oldSDKManDir == null) {
                System.clearProperty("shogun.sdkman.dir");
            } else {
                System.setProperty("shogun.sdkman.dir", oldSDKManDir);
            }
        }
    }
}