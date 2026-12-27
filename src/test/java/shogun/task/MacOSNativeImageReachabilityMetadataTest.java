package shogun.task;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MacOSNativeImageReachabilityMetadataTest {
    @Test
    void registersMacOSTrayMenuAndLocaleNativeAccess() throws IOException {
        String metadata;
        try (InputStream input = getClass().getResourceAsStream(
                "/META-INF/native-image/shogun/shogun/reachability-metadata.json")) {
            if (input == null) {
                throw new IOException("Native Image reachability metadata was not found.");
            }
            metadata = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        String trayIconEntry = typeEntry(metadata, "sun.lwawt.macosx.CTrayIcon");
        String eventEntry = typeEntry(metadata, "sun.lwawt.macosx.NSEvent");
        String menuItemEntry = typeEntry(metadata, "sun.lwawt.macosx.CMenuItem");
        String localeEntry = typeEntry(metadata, "java.util.Locale");
        assertAll(
                () -> assertTrue(localeEntry.contains("\"jniAccessible\": true")),
                () -> assertTrue(hasMethod(localeEntry, "<init>", "java.lang.String", "java.lang.String",
                        "java.lang.String")),
                () -> assertTrue(trayIconEntry.contains("\"jniAccessible\": true")),
                () -> assertTrue(hasMethod(trayIconEntry, "getPopupMenuModel")),
                () -> assertTrue(hasMethod(trayIconEntry, "handleMouseEvent", "sun.lwawt.macosx.NSEvent")),
                () -> assertTrue(eventEntry.contains("\"jniAccessible\": true")),
                () -> assertTrue(hasMethod(eventEntry, "<init>", "int", "int", "short",
                        "java.lang.String", "java.lang.String")),
                () -> assertTrue(hasMethod(eventEntry, "<init>", "int", "int", "int", "int", "int", "int",
                        "int", "int", "double", "double", "int")),
                () -> assertTrue(menuItemEntry.contains("\"jniAccessible\": true")),
                () -> assertTrue(hasMethod(menuItemEntry, "handleAction", "long", "int"))
        );
    }

    private static boolean hasMethod(String typeEntry, String name, String... parameterTypes) {
        StringBuilder methodPattern = new StringBuilder("\"name\": \"")
                .append(Pattern.quote(name))
                .append("\",\\s*\"parameterTypes\":\\s*\\[");
        for (int i = 0; i < parameterTypes.length; i++) {
            methodPattern.append("\\s*\"").append(Pattern.quote(parameterTypes[i])).append("\"");
            if (i < parameterTypes.length - 1) {
                methodPattern.append(",");
            }
        }
        methodPattern.append("\\s*\\]");
        return Pattern.compile(methodPattern.toString()).matcher(typeEntry).find();
    }

    private static String typeEntry(String metadata, String type) {
        int start = metadata.indexOf("\"type\": \"" + type + "\"");
        if (start < 0) {
            return "";
        }
        int end = metadata.indexOf("\"type\":", start + 1);
        return metadata.substring(start, end < 0 ? metadata.length() : end);
    }
}
