package shogun.sdk;

import org.slf4j.Logger;
import shogun.logging.LoggerFactory;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SDKCache {
    private final static Logger logger = LoggerFactory.getLogger();
    private static final int MAGIC = 0x5348474e;
    private static final int FORMAT_VERSION = 1;
    private static final int MAX_CACHE_SIZE = 4 * 1024 * 1024;
    private static final int MAX_ITEMS = 10000;
    private static final long MAX_CACHE_AGE_MILLIS = 24 * 60 * 60 * 1000L;

    private final Path cacheFile;

    public SDKCache() {
        String sdkManDir = SDK.getSDK_MAN_DIR();
        String configuredCacheDir = System.getProperty("shogun.cache.dir");
        Path cacheDir = configuredCacheDir == null || configuredCacheDir.isEmpty()
                ? Paths.get(System.getProperty("user.home"), ".shogun", "cache")
                : Paths.get(configuredCacheDir);
        this.cacheFile = cacheDir.resolve("sdk-list-" + fingerprint(sdkManDir) + ".bin");
    }

    public synchronized Snapshot load() {
        if (!Files.isRegularFile(cacheFile)) {
            return Snapshot.empty();
        }
        try {
            if (MAX_CACHE_SIZE < Files.size(cacheFile)) {
                throw new IOException("Cache exceeds maximum size");
            }
            try (DataInputStream input = new DataInputStream(Files.newInputStream(cacheFile))) {
                if (input.readInt() != MAGIC || input.readInt() != FORMAT_VERSION) {
                    throw new IOException("Unsupported cache format");
                }
                long updatedAt = input.readLong();
                String sdkVersion = input.readUTF();
                boolean offline = input.readBoolean();
                boolean updateAvailable = input.readBoolean();
                int candidateCount = readCount(input);
                List<String> candidates = new ArrayList<>(candidateCount);
                for (int i = 0; i < candidateCount; i++) {
                    candidates.add(input.readUTF());
                }
                int candidateVersionCount = readCount(input);
                Map<String, List<Version>> versions = new LinkedHashMap<>();
                for (int i = 0; i < candidateVersionCount; i++) {
                    String candidate = input.readUTF();
                    int versionCount = readCount(input);
                    List<Version> candidateVersions = new ArrayList<>(versionCount);
                    for (int j = 0; j < versionCount; j++) {
                        candidateVersions.add(readVersion(input));
                    }
                    versions.put(candidate, candidateVersions);
                }
                if (input.read() != -1) {
                    throw new IOException("Unexpected trailing cache data");
                }
                return new Snapshot(candidates, versions, sdkVersion, offline, updateAvailable, updatedAt);
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Ignoring invalid SDK cache at {}", cacheFile, e);
            return Snapshot.empty();
        }
    }

    public synchronized void saveCandidates(List<String> candidates) {
        Snapshot snapshot = load();
        write(new Snapshot(candidates, snapshot.versions(), snapshot.sdkVersion(), snapshot.offline(),
                snapshot.updateAvailable(), System.currentTimeMillis()));
    }

    public synchronized void saveVersions(String candidate, List<Version> versions) {
        Snapshot snapshot = load();
        Map<String, List<Version>> updatedVersions = new LinkedHashMap<>(snapshot.versions());
        updatedVersions.put(candidate, versions);
        write(new Snapshot(snapshot.candidates(), updatedVersions, snapshot.sdkVersion(), snapshot.offline(),
                snapshot.updateAvailable(), System.currentTimeMillis()));
    }

    public synchronized void saveSDKStatus(String sdkVersion, boolean offline, boolean updateAvailable) {
        Snapshot snapshot = load();
        write(new Snapshot(snapshot.candidates(), snapshot.versions(), sdkVersion, offline, updateAvailable,
                System.currentTimeMillis()));
    }

    Path cacheFile() {
        return cacheFile;
    }

    private void write(Snapshot snapshot) {
        Path temporaryFile = null;
        try {
            Files.createDirectories(cacheFile.getParent());
            temporaryFile = Files.createTempFile(cacheFile.getParent(), cacheFile.getFileName().toString(), ".tmp");
            try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(temporaryFile))) {
                output.writeInt(MAGIC);
                output.writeInt(FORMAT_VERSION);
                output.writeLong(snapshot.updatedAt());
                output.writeUTF(snapshot.sdkVersion());
                output.writeBoolean(snapshot.offline());
                output.writeBoolean(snapshot.updateAvailable());
                output.writeInt(snapshot.candidates().size());
                for (String candidate : snapshot.candidates()) {
                    output.writeUTF(candidate);
                }
                output.writeInt(snapshot.versions().size());
                for (Map.Entry<String, List<Version>> entry : snapshot.versions().entrySet()) {
                    output.writeUTF(entry.getKey());
                    List<Version> cacheableVersions = entry.getValue().stream()
                            .filter(version -> !(version instanceof NotRegisteredVersion))
                            .toList();
                    output.writeInt(cacheableVersions.size());
                    for (Version version : cacheableVersions) {
                        writeVersion(output, version);
                    }
                }
            }
            if (MAX_CACHE_SIZE < Files.size(temporaryFile)) {
                throw new IOException("Cache exceeds maximum size");
            }
            try {
                Files.move(temporaryFile, cacheFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, cacheFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Failed to save SDK cache at {}", cacheFile, e);
        } finally {
            if (temporaryFile != null) {
                try {
                    Files.deleteIfExists(temporaryFile);
                } catch (IOException e) {
                    logger.debug("Failed to remove temporary SDK cache file {}", temporaryFile, e);
                }
            }
        }
    }

    private static void writeVersion(DataOutputStream output, Version version) throws IOException {
        output.writeBoolean(version instanceof JavaVersion);
        output.writeUTF(version.getCandidate());
        output.writeBoolean(version.use);
        output.writeUTF(version.getVersion());
        output.writeUTF(version.getStatus());
        if (version instanceof JavaVersion javaVersion) {
            output.writeUTF(javaVersion.getVendor());
            output.writeUTF(javaVersion.getDist());
            output.writeUTF(javaVersion.getIdentifier());
        }
    }

    private static Version readVersion(DataInputStream input) throws IOException {
        boolean javaVersion = input.readBoolean();
        String candidate = input.readUTF();
        boolean use = input.readBoolean();
        String version = input.readUTF();
        String status = input.readUTF();
        if (javaVersion) {
            return new JavaVersion(candidate, input.readUTF(), use, version, input.readUTF(), status, input.readUTF());
        }
        return new Version(candidate, use, version, status);
    }

    private static int readCount(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count < 0 || MAX_ITEMS < count) {
            throw new IOException("Invalid item count in SDK cache");
        }
        return count;
    }

    private static String fingerprint(String sdkManDir) {
        String sdkVersion = "";
        try {
            sdkVersion = Files.readString(Paths.get(sdkManDir, "var", "version")).trim();
        } catch (IOException ignored) {
        }
        String environment = sdkManDir + '\0' + sdkVersion + '\0' + System.getProperty("os.name") + '\0'
                + System.getProperty("os.arch");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(environment.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(String.format("%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record Snapshot(List<String> candidates, Map<String, List<Version>> versions, String sdkVersion,
                           boolean offline, boolean updateAvailable, long updatedAt) {
        public Snapshot {
            candidates = List.copyOf(candidates);
            Map<String, List<Version>> immutableVersions = new LinkedHashMap<>();
            versions.forEach((candidate, candidateVersions) -> immutableVersions.put(candidate, List.copyOf(candidateVersions)));
            versions = Collections.unmodifiableMap(immutableVersions);
            sdkVersion = sdkVersion == null ? "" : sdkVersion;
        }

        public boolean hasCachedData() {
            return !sdkVersion.isEmpty() || !candidates.isEmpty()
                    || versions.values().stream().anyMatch(candidateVersions -> !candidateVersions.isEmpty());
        }

        public boolean isFresh(long now) {
            return hasCachedData() && 0 <= updatedAt && updatedAt <= now
                    && now - updatedAt <= MAX_CACHE_AGE_MILLIS;
        }

        private static Snapshot empty() {
            return new Snapshot(List.of(), Map.of(), "", false, false, 0);
        }
    }
}
