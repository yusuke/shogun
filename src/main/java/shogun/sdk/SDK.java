package shogun.sdk;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import shogun.logging.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class SDK {
    private final static Logger logger = LoggerFactory.getLogger();
    public final static String SHOGUN_VERSION;

    static {
        Properties p = new Properties();
        try {
            p.load(SDK.class.getResourceAsStream("/version.properties"));
        } catch (IOException e) {
            logger.debug("exception while loading version.properties", e);
        }
        SHOGUN_VERSION = p.getProperty("version", "unknown");
        logger.info("SHOGUN_VERSION: {}", SHOGUN_VERSION);
    }

    public boolean isInstalled() {
        return Files.exists(Paths.get(getSDK_MAN_DIR(), "bin", "sdkman-init.sh"));
    }

    public String install() {
        if (isInstalled()) {
            throw new IllegalStateException("SDKMAN! already installed.");
        }
        String rcUpdateOption = System.getProperty("shogun.sdkman.dir") == null ? "" : " -s 'rcupdate=false'";
        return SDKLauncher.exec(String.format("export SDKMAN_DIR=%s;curl -s \"https://get.sdkman.io\" | bash%s",
                shellQuote(getSDK_MAN_DIR()), rcUpdateOption)).trim();
    }

    public String updateSDKMAN() {
        if (!isUpdateAvailable()) {
            throw new IllegalStateException("SDKMAN! is up to date.");
        }
        return runSDK("update");
    }

    public String getVersion() {
        return parseSDKVersion(runSDK("version"));
    }

    public String refreshVersion() {
        SDKLauncher.ExecutionResult result = SDKLauncher.execWithResult(sdkCommand("version"));
        if (result.exitCode() != 0) {
            throw new IllegalStateException("Failed to refresh SDKMAN! version");
        }
        return parseSDKVersion(result.output());
    }

    @NotNull
    private File getArchiveDir() {
        return Paths.get(SDK.getSDK_MAN_DIR(), "archives").toFile();
    }

    boolean isArchiveExists() {
        File archiveDir = getArchiveDir();
        if (archiveDir.exists() && archiveDir.isDirectory()) {
            //noinspection ConstantConditions
            for (File file : archiveDir.listFiles()) {
                if (file.isFile()) {
                    return true;
                }
            }
        }
        return false;
    }

    public void flushArchives() {
        File archiveDir = getArchiveDir();
        if (archiveDir.exists() && archiveDir.isDirectory()) {
            //noinspection ConstantConditions
            for (File file : archiveDir.listFiles()) {
                if (file.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }
    }


    public String getArchivesSize() {
        File archiveDir = getArchiveDir();
        long size = 0;
        if (archiveDir.exists() && archiveDir.isDirectory()) {
            //noinspection ConstantConditions
            for (File file : archiveDir.listFiles()) {
                if (file.isFile()) {
                    size += file.length();
                }
            }
        }
        return Version.toSizeStr(size);
    }


    String parseSDKVersion(String versionString) {
        checkStatus(versionString);
        String[] split = versionString.trim().split("\n");
        for (int i = split.length - 1; i >= 0; i--) {
            String line = split[i].trim();
            if (line.startsWith("SDKMAN ") || line.startsWith("SDKMAN! ")) {
                return line;
            }
        }
        for (String line : split) {
            String trimmedLine = line.trim();
            if (trimmedLine.startsWith("script: ")) {
                return "SDKMAN " + trimmedLine.substring("script: ".length());
            }
        }
        return split[split.length - 1].trim();
    }

    public List<Version> list(String candidate) {
        return parseVersions(candidate, SDKLauncher.exec(sdkListCommand("list " + candidate)).trim());
    }

    public List<Version> refreshList(String candidate) {
        RefreshResult<Version> result = refreshVersions(candidate);
        if (!result.successful()) {
            throw new IllegalStateException("Failed to refresh SDKMAN! versions for " + candidate);
        }
        return result.items();
    }

    public RefreshResult<Version> refreshVersions(String candidate) {
        SDKLauncher.ExecutionResult result = SDKLauncher.execWithResult(sdkListCommand("list " + candidate));
        checkStatus(result.output());
        List<Version> versions = result.exitCode() == 0 ? parseVersions(candidate, result.output().trim()) : List.of();
        boolean successful = result.exitCode() == 0 && !isOffline() && !versions.isEmpty();
        if (result.exitCode() == 0 && versions.isEmpty()) {
            logger.warn("SDKMAN! returned no versions for {}", candidate);
        }
        return new RefreshResult<>(versions, successful, isOffline());
    }

    private boolean wasUpdateAvailableLastTime = false;

    public boolean isUpdateAvailable() {
        return wasUpdateAvailableLastTime;
    }

    private boolean wasOfflineLastTime = false;

    public boolean isOffline() {
        return wasOfflineLastTime;
    }

    void checkStatus(String status) {
        wasOfflineLastTime = status.contains("INTERNET NOT REACHABLE!") || status.contains("Offline:");
        wasUpdateAvailableLastTime = status.contains("SDKMAN is out-of-date and requires an update.");
    }

    List<Version> parseVersions(String candidate, String response) {
        checkStatus(response);
        if (!isOffline() && candidate.equals("java")) {
            return parseJavaVersions(response);
        }
        List<List<Version>> versionListList = new ArrayList<>();
        for (String line : response.split("\n")) {
            if ((isOffline() && line.matches("^ [*>].*$")) || (!isOffline() && (line.startsWith(" ") && !line.contains("$") && !line.trim().isEmpty()))) {
                // line contains version
                String status = "";
                boolean currentlyInUse = false;
                String version;

                // versions are ordered as follows:
                // 1 4 7  <- versionListInOneLine
                // 2 5
                // 3 6
                List<Version> versionListInOneLine = new ArrayList<>();
                for (String element : line.replaceAll(" +", " ").trim().split(" ")) {
                    // + - local version
                    // * - installed
                    // > - currently in use
                    if (element.matches("[+*>]")) {
                        switch (element) {
                            case "+":
                                status = "local only";
                                break;
                            case ">":
                                currentlyInUse = true;
                                status = "installed";
                                break;
                            case "*":
                                status = "installed";
                        }
                    } else {
                        version = element;
                        versionListInOneLine.add(new Version(candidate, currentlyInUse, version, status));
                        status = "";
                        currentlyInUse = false;
                    }
                }
                versionListList.add(versionListInOneLine);
            }
        }
        List<Version> versionList = new ArrayList<>();
        if (0 < versionListList.size()) {
            int numberOfColumns = versionListList.get(0).size();
            for (int i = 0; i < numberOfColumns; i++) {
                for (List<Version> versions : versionListList) {
                    if (i < versions.size()) {
                        versionList.add(versions.get(i));
                    }
                }
            }
        }
        return versionList;
    }

    public List<String> listCandidates() {
        return parseList(Arrays.asList(SDKLauncher.exec(sdkListCommand("list")).trim().split("\n")));
    }

    public List<String> refreshListCandidates() {
        RefreshResult<String> result = refreshCandidates();
        if (!result.successful()) {
            throw new IllegalStateException("Failed to refresh SDKMAN! candidates");
        }
        return result.items();
    }

    public RefreshResult<String> refreshCandidates() {
        SDKLauncher.ExecutionResult result = SDKLauncher.execWithResult(sdkListCommand("list"));
        checkStatus(result.output());
        List<String> candidates = result.exitCode() == 0
                ? parseList(Arrays.asList(result.output().trim().split("\n"))) : List.of();
        boolean successful = result.exitCode() == 0 && !isOffline() && !candidates.isEmpty();
        return new RefreshResult<>(candidates, successful, isOffline());
    }

    public record RefreshResult<T>(List<T> items, boolean successful, boolean offline) {
        public RefreshResult {
            items = List.copyOf(items);
        }
    }

    static List<String> parseList(List<String> list) {
        return list.stream().filter(e -> e.contains("$ sdk install ")).map(e -> e.split("sdk install ")[1]).collect(Collectors.toList());
    }

    private List<Version> parseJavaVersions(String string) {
        List<Version> versionList = new ArrayList<>(50);
        var javaCandidatesDir = Paths.get(getSDK_MAN_DIR(), "candidates", "java");
        String[] versions = string.split("\n");
        String lastVendor = "";
        for (String line : versions) {
            if (line.contains("|") && !(line.contains("Vendor") && line.contains("Use"))) {
                // line contains version
                String[] split = line.split("\\|");
                if (split.length < 4) {
                    logger.debug("Skipping unsupported Java version line: {}", line);
                    continue;
                }
                String vendor = split[0].trim();
                if (vendor.length() == 0) {
                    vendor = lastVendor;
                } else {
                    lastVendor = vendor;
                }
                boolean use = split[1].contains(">");
                String versionStr = split[2].trim();
                String dist = split.length >= 6 ? split[3].trim() : "";
                String identifier = split.length >= 6 ? split[5].trim() : split[3].trim();
                String status = split.length >= 6 ? split[4].trim() : getJavaVersionStatus(javaCandidatesDir, identifier);
                versionList.add(new JavaVersion("java", vendor, use, versionStr, dist, status, identifier));
            }
        }

        return versionList;
    }

    public void install(Version version) {
        install(version, null);
    }

    public void install(Version version, Consumer<String> progressConsumer) {
        if (version instanceof NotRegisteredVersion) {
            installLocal(version.getCandidate(), version.getIdentifier(), version.getPath());
        } else {
            StringBuilder progress = new StringBuilder(6); // Max is 100.0%
            runSDK(String.format("install %s %s", version.getCandidate(), version.getIdentifier()),
                    progressConsumer == null ? ch -> {} : ch -> {
                if (Character.isDigit(ch) || ch == '.') {
                    progress.append(ch);
                    return;
                } else if (ch == '%') {
                    progress.append(ch);
                    progressConsumer.accept(progress.toString());
                }
                progress.setLength(0);
            });
        }
    }

    /**
     * @param candidate  candidate
     * @param identifier identifier
     * @param path       local path
     * @return true if the
     */
    boolean installLocal(String candidate, String identifier, String path) {
        if (identifier.contains(" ")) {
            throw new IllegalArgumentException("identifier should not contain white space(s).");
        }
        Path candidatePath = Paths.get(getSDK_MAN_DIR(), "candidates", candidate, identifier);
        if (Files.exists(candidatePath, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        var installPath = escape(path);
        if (Platform.isWindows) {
            var matcher = Pattern.compile("^[/]?([a-zA-Z])[:]?[\\\\|/]?(.*)$").matcher(installPath);
            if (matcher.matches()) {
                installPath = matcher.replaceAll("/$1/$2").replaceAll("\\\\", "/");
            }
        }
        String result = runSDK(String.format("install %s %s %s", candidate, escape(identifier), installPath));
        return !result.contains("Invalid path!") && !result.contains("already installed.")
                && Files.exists(candidatePath, LinkOption.NOFOLLOW_LINKS);
    }

    private String escape(String string) {
        return string.replaceAll(" ", "\\\\ ");
    }

    public void uninstall(Version version) {
        runSDK(String.format("uninstall --force %s %s", version.getCandidate(), escape(version.getIdentifier())));
    }

    void uninstall(String candidate, String identifier) {
        runSDK(String.format("uninstall --force %s %s", candidate, escape(identifier)));
    }

    private String getJavaVersionStatus(Path javaCandidatesDir, String identifier) {
        var versionPath = javaCandidatesDir.resolve(identifier);
        if (Files.isSymbolicLink(versionPath)) {
            return "local only";
        }
        return Files.exists(versionPath) ? "installed" : "";
    }

    public List<String> getInstalledCandidates() {
        if (!isInstalled()) {
            throw new IllegalStateException("SDKMAN! not installed!");
        }
        var candidates = new ArrayList<String>();
        File[] candidateDirs = Paths.get(getSDK_MAN_DIR(), "candidates").toFile().listFiles();
        if (candidateDirs != null) {
            for (File file : candidateDirs) {
                if (file.isDirectory()) {
                    File[] files = file.listFiles();
                    if (files != null && 0 < files.length) {
                        candidates.add(file.getName());
                    }
                }
            }
        }
        return candidates;
    }

    public void makeDefault(String candidate, Version version) {
        runSDK(String.format("default %s %s", candidate, version.getIdentifier()));
    }

    public static String runSDK(String command) {
        return SDKLauncher.exec(sdkCommand(command)).trim();
    }

    public static void runSDK(String command, Consumer<Character> consumer) {
        SDKLauncher.exec(consumer, sdkCommand(command));
    }

    private static String sdkCommand(String command) {
        return String.format("%s;sdk %s", sdkCommandPrefix(), command);
    }

    private static String sdkListCommand(String command) {
        return String.format("%s;%s;sdk %s", sdkCommandPrefix(), sdkListCurlFunction(), command);
    }

    private static String sdkCommandPrefix() {
        return String.format("export SDKMAN_DIR=%s;[ \"${BASH_VERSINFO[0]:-4}\" -lt 4 ] && unset BASH_VERSION;source \"$SDKMAN_DIR/bin/sdkman-init.sh\"",
                shellQuote(getSDK_MAN_DIR()));
    }

    static String sdkListCurlFunction() {
        return "curl() { command curl --connect-timeout 1 --max-time 1.25 --retry 1 --retry-delay 0 \"$@\"; }";
    }

    private static String shellQuote(String string) {
        return "'" + string.replace("'", "'\\''") + "'";
    }

    static List<String> listLocallyInstalledPaths() {
        File file = Paths.get(SDK.getSDK_MAN_DIR(), "candidates", "java").toFile();
        List<String> list = new ArrayList<>();
        if (file.exists() && file.isDirectory()) {
            File[] files = file.listFiles();
            if (files != null) {
                for (File file1 : files) {
                    if (Files.isSymbolicLink(file1.toPath()) && !file1.getName().equals("current")) {
                        try {
                            list.add(Files.readSymbolicLink(file1.toPath()).toFile().getAbsolutePath());
                        } catch (IOException ignore) {
                        }
                    }
                }
            }
        }
        return list;
    }


    private static volatile String sdkManDir;

    static String getSDK_MAN_DIR() {
        String configuredSDKManDir = System.getProperty("shogun.sdkman.dir");
        if (configuredSDKManDir != null && !configuredSDKManDir.isEmpty()) {
            return configuredSDKManDir;
        }
        if (sdkManDir == null) {
            synchronized (SDK.class) {
                if (sdkManDir == null) {
                    sdkManDir = SDKLauncher.exec("source ~/.bash_profile>/dev/null 2>&1;echo $SDKMAN_DIR").trim();
                    var matcher = Pattern.compile("^/([a-zA-Z])(/.*)$").matcher(sdkManDir);
                    if (matcher.matches()) {
                        sdkManDir = matcher.replaceFirst("$1:$2");
                    }
                    logger.debug("SDKMAN_DIR: {}", sdkManDir);
                }
            }
        }
        return sdkManDir;
    }
}
