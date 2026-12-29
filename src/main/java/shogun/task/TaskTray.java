package shogun.task;

import org.slf4j.Logger;
import shogun.logging.LoggerFactory;
import shogun.sdk.*;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.text.MessageFormat;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static javax.swing.JOptionPane.QUESTION_MESSAGE;

public class TaskTray {
    private final static Logger logger = LoggerFactory.getLogger();
    private final ResourceBundle bundle = ResourceBundle.getBundle("message", Locale.getDefault());

    private final SDK sdk = new SDK();
    private SDKCache sdkCache;
    private volatile String sdkVersionLabel = "SDKMAN";
    private volatile boolean sdkOffline;
    private volatile boolean sdkUpdateAvailable;
    private final Object sdkStatusLock = new Object();
    private long sdkStatusRefreshGeneration;
    private SystemTray tray;
    private TrayIcon icon;
    // for the test purpose, set true to skip confirmation dialogs
    boolean skipConfirmation = false;
    final PopupMenu popup = new PopupMenu();
    final Menu availableCandidatesMenu = new Menu(getMessage(Messages.availableCandidates));
    MenuItem versionMenu = new Menu();
    private final MenuItem shogunVersionMenu = new MenuItem("Shogun " + SDK.SHOGUN_VERSION);
    private final MenuItem flushArchivesMenu = new MenuItem();
    private final MenuItem quitMenu = new MenuItem(getMessage(Messages.quit));
    private final ProgressTooltip progressTooltip = new ProgressTooltip();

    private final Frame thisFrameMakesDialogsAlwaysOnTop = new Frame();
    private final SparkleUpdateService sparkleUpdateService;
    private final List<Image> animatedDuke;
    private final DukeThread duke;

    public TaskTray() {
        animatedDuke = new ArrayList<>();
        logger.debug("Loading Duke images.");
        for (int i = 0; i < 12; i++) {
            Image image = Toolkit.getDefaultToolkit().createImage(ClassLoader.getSystemResource("images/duke-64x64-anim" + i + ".png"));
            animatedDuke.add(image);
        }
        duke = new DukeThread();
        sparkleUpdateService = SparkleUpdateService.create(thisFrameMakesDialogsAlwaysOnTop);
        flushArchivesMenu.addActionListener(e -> flushArchivesClicked());
        invokeLater(() -> {
            shogunVersionMenu.setEnabled(sparkleUpdateService.isEnabled());
            shogunVersionMenu.addActionListener(e -> execute(sparkleUpdateService::checkForUpdates));
            popup.add(availableCandidatesMenu);
            popup.add(shogunVersionMenu);
            quitMenu.addActionListener(e -> quit());
            popup.add(quitMenu);
            if (sparkleUpdateService.isEnabled()) {
                execute(sparkleUpdateService::checkForUpdates);
            }
        });
    }

    private void setFlushArchivesMenuLabel() {
        flushArchivesMenu.setLabel(getMessage(Messages.flushArchives, sdk.getArchivesSize()));
    }


    private void invokeLater(Runnable runnable) {
        if (Thread.currentThread().getName().startsWith("AWT-EventQueue")) {
            // already in event queue
            runnable.run();
        } else {
            EventQueue.invokeLater(taskActivity.track(() -> {
                try {
                    runnable.run();
                } catch (Exception e) {
                    logger.error("Exception in execute", e);
                }
            }));
        }
    }

    private void execute(Runnable runnable) {
        if (taskQueue.isWorkerThread()) {
            // already in execute thread
            runnable.run();
        } else {
            taskQueue.execute(taskActivity.track(() -> {
                try {
                    runnable.run();
                } catch (Exception e) {
                    logger.error("Exception in execute", e);
                }
            }));
        }
    }

    void executeInBackground(String label, Runnable runnable) {
        executeInBackground(label, runnable, true);
    }

    private void executeInBackground(String label, Runnable runnable, boolean animate) {
        taskQueue.executeInBackground(taskActivity.track(trackBackgroundTask(label, runnable), animate));
    }

    private final BackgroundTaskTracker backgroundTaskTracker = new BackgroundTaskTracker(this::backgroundTaskChanged);

    private Runnable trackBackgroundTask(String label, Runnable runnable) {
        return backgroundTaskTracker.track(label, () -> {
            try {
                runnable.run();
            } catch (Exception e) {
                logger.error("Exception in execute", e);
            }
        });
    }

    private void backgroundTaskChanged(BackgroundTaskTracker.Event event) {
        invokeLater(() -> {
            if (event.started()) {
                progressTooltip.update(event.task().id(), event.task().label());
            } else {
                progressTooltip.remove(event.task().id());
            }
            updateToolTip();
        });
    }

    void updateProgressTooltip(Object id, String label) {
        progressTooltip.update(id, label);
        updateToolTip();
    }

    void removeProgressTooltip(Object id) {
        progressTooltip.remove(id);
        updateToolTip();
    }

    private void updateToolTip() {
        if (icon != null) {
            icon.setToolTip(progressTooltip.getToolTip());
        }
    }

    private void refreshMenuClicked() {
        execute(this::initializeMenuItems);
    }


    private void installSDK() {
        execute(() -> {
            sdk.install();
            initializeMenuItems();
        });
    }

    private void updateSDK() {
        if (sdkUpdateAvailable) {
            execute(() -> {
                invalidateSDKStatusRefresh();
                sdk.getVersion();
                if (sdk.isUpdateAvailable()) {
                    sdk.updateSDKMAN();
                }
                initializeMenuItems();
            });
        }
    }


    private void flushArchivesClicked() {
        execute(() -> {
            sdk.flushArchives();
            invokeLater(TaskTray.this::setFlushArchivesMenuLabel);
        });
    }

    private final TaskActivity taskActivity = new TaskActivity();

    void waitForActionToFinish() throws InterruptedException {
        waitForActionToFinish(60, TimeUnit.SECONDS);
    }

    boolean waitForActionToFinish(long timeout, TimeUnit unit) throws InterruptedException {
        return taskActivity.awaitIdle(timeout, unit);
    }

    class DukeThread extends Thread {
        DukeThread() {
            setName("Duke roller");
            setDaemon(true);
        }

        public void run() {
            while (true) {
                try {
                    taskActivity.awaitActive();
                } catch (InterruptedException ignored) {
                }
                while (taskActivity.isActive()) {
                    for (Image animation : animatedDuke) {
                        EventQueue.invokeLater(() -> taskActivity.runIfActive(() -> {
                            if (icon != null) {
                                icon.setImage(animation);
                            }
                        }));
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException ignore) {
                        }
                        if (!taskActivity.isActive()) {
                            break;
                        }
                    }
                }
                EventQueue.invokeLater(() -> taskActivity.runIfIdle(() -> {
                    if (icon != null) {
                        icon.setImage(animatedDuke.get(0));
                    }
                }));
            }
        }
    }

    private final ImageIcon dialogIcon = new ImageIcon(Toolkit.getDefaultToolkit().createImage(ClassLoader.getSystemResource("images/duke-128x128.png")));

    private final TaskQueue taskQueue = new TaskQueue();

    static int showConfirmationDialog(Window owner, Icon icon, String title, String message) {
        JOptionPane optionPane = new JOptionPane(message, QUESTION_MESSAGE, JOptionPane.OK_CANCEL_OPTION, icon);
        JDialog dialog = optionPane.createDialog(owner, title);
        dialog.setAutoRequestFocus(true);
        Platform.isMac(() -> {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
                Desktop.getDesktop().requestForeground(true);
            }
        });
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                EventQueue.invokeLater(() -> {
                    dialog.toFront();
                    dialog.requestFocus();
                    optionPane.selectInitialValue();
                });
            }
        });
        dialog.setVisible(true);
        dialog.dispose();

        Object value = optionPane.getValue();
        return value instanceof Integer ? (Integer) value : JOptionPane.CLOSED_OPTION;
    }


    public void show() {
        thisFrameMakesDialogsAlwaysOnTop.setAlwaysOnTop(true);
        EventQueue.invokeLater(() -> {
            logger.debug("Preparing task tray.");
            tray = SystemTray.getSystemTray();
            createTrayIcon();
            try {
                tray.add(icon);
                logger.info("Task tray icon registered.");
            } catch (AWTException e) {
                logger.error("Could not register the task tray icon.", e);
                quit();
            }
        });
        duke.start();
        execute(() -> initializeMenuItems(false));
        if (sparkleUpdateService.isEnabled()) {
            execute(sparkleUpdateService::checkForUpdates);
        }
    }

    TrayIcon createTrayIcon() {
        icon = new TrayIcon(animatedDuke.get(0), progressTooltip.getToolTip(), popup);
        icon.setImageAutoSize(true);
        return icon;
    }

    private void quit() {
        invokeLater(() -> tray.remove(icon));
        sparkleUpdateService.close();
        MacOSNativeImageEventLoop.stop();
        System.exit(0);
    }

    private final Map<String, Candidate> candidateMap = new ConcurrentHashMap<>();

    private void initializeMenuItems() {
        initializeMenuItems(true);
    }

    private synchronized void initializeMenuItems(boolean forceRefresh) {
        logger.debug("Initializing menu items.");
        boolean sdkInstalled = sdk.isInstalled();
        if (!sdkInstalled) {
            sdkVersionLabel = "SDKMAN";
            sdkOffline = false;
            sdkUpdateAvailable = false;
            initializeVersionMenu();
            return;
        }

        if (sdkCache == null) {
            sdkCache = new SDKCache();
        }
        SDKCache.Snapshot snapshot = sdkCache.load();
        boolean animateRefresh = !snapshot.hasCachedData();
        if (!snapshot.sdkVersion().isEmpty()) {
            sdkVersionLabel = snapshot.sdkVersion();
        }
        sdkOffline = snapshot.offline();
        sdkUpdateAvailable = snapshot.updateAvailable();

        Set<String> installedCandidates = new TreeSet<>(sdk.getInstalledCandidates());
        boolean refreshFromSDK = forceRefresh || !snapshot.isFresh(System.currentTimeMillis());
        Set<String> candidates = new TreeSet<>(installedCandidates);
        candidates.addAll(snapshot.candidates());
        candidates.addAll(candidateMap.keySet());
        initializeVersionMenu();

        for (String candidate : candidates) {
            boolean installed = installedCandidates.contains(candidate);
            Candidate candidateMenu = candidateMap.computeIfAbsent(candidate, name -> new Candidate(name, installed));
            List<Version> cachedVersions = snapshot.versions().get(candidate);
            candidateMenu.showCachedVersions(cachedVersions == null ? List.of() : cachedVersions,
                    !refreshFromSDK || cachedVersions == null);
        }

        long statusGeneration;
        synchronized (sdkStatusLock) {
            statusGeneration = ++sdkStatusRefreshGeneration;
        }
        if (refreshFromSDK) {
            executeInBackground(getMessage(Messages.refreshSDKStatus), () -> refreshSDKStatus(statusGeneration), animateRefresh);
            executeInBackground(getMessage(Messages.refreshCandidates), this::refreshCandidateNames, animateRefresh);
            candidates.forEach(candidate -> executeInBackground(getMessage(Messages.refreshVersions, candidate),
                    () -> candidateMap.get(candidate).refreshMenus(), animateRefresh));
        }
    }

    private void invalidateSDKStatusRefresh() {
        synchronized (sdkStatusLock) {
            sdkStatusRefreshGeneration++;
        }
    }

    private void refreshSDKStatus(long generation) {
        SDK statusSDK = new SDK();
        try {
            String version = statusSDK.refreshVersion();
            boolean offline = statusSDK.isOffline();
            boolean updateAvailable = statusSDK.isUpdateAvailable();
            synchronized (sdkStatusLock) {
                if (generation != sdkStatusRefreshGeneration) {
                    return;
                }
                sdkVersionLabel = version;
                sdkOffline = offline;
                sdkUpdateAvailable = updateAvailable;
                sdkCache.saveSDKStatus(version, offline, updateAvailable);
            }
            initializeVersionMenu();
        } catch (RuntimeException e) {
            logger.warn("Failed to refresh SDKMAN! status; retaining cached status", e);
        }
    }

    private void refreshCandidateNames() {
        SDK candidatesSDK = new SDK();
        SDK.RefreshResult<String> result = candidatesSDK.refreshCandidates();
        if (!result.successful()) {
            logger.debug("Could not refresh SDKMAN! candidates; retaining cached list");
            return;
        }
        sdkCache.saveCandidates(result.items());
        Set<String> installedCandidates = new HashSet<>(sdk.getInstalledCandidates());
        for (String candidate : result.items()) {
            boolean[] created = {false};
            Candidate candidateMenu = candidateMap.computeIfAbsent(candidate, name -> {
                created[0] = true;
                return new Candidate(name, installedCandidates.contains(name));
            });
            if (created[0]) {
                executeInBackground(getMessage(Messages.refreshVersions, candidate), candidateMenu::refreshMenus);
            }
        }
    }

    void initializeVersionMenu() {
        MenuItem oldVersionMenu = versionMenu;
        MenuItem newVersionMenu;
        if (sdk.isInstalled()) {
            Menu menu = new Menu();
            String label = sdkVersionLabel;
            if (sdkOffline) {
                label += " (" + getMessage(Messages.offline) + ")";
            }
            if (sdkUpdateAvailable) {
                label += " (" + getMessage(Messages.updateAvailable) + ")";
                MenuItem updateMenu = new MenuItem(getMessage(Messages.updateSDKMan));
                updateMenu.addActionListener(e -> updateSDK());
                menu.add(updateMenu);
            }
            menu.setLabel(label);

            MenuItem refreshMenu = new MenuItem(getMessage(Messages.refresh));
            refreshMenu.addActionListener(e -> refreshMenuClicked());
            menu.add(refreshMenu);
            menu.add(flushArchivesMenu);
            newVersionMenu = menu;
        } else {
            MenuItem installMenu = new MenuItem(getMessage(Messages.installSDKMan));
            installMenu.addActionListener(e -> installSDK());
            newVersionMenu = installMenu;
        }
        versionMenu = newVersionMenu;
        invokeLater(() -> {
            popup.remove(oldVersionMenu);
            if (sdk.isInstalled()) {
                setFlushArchivesMenuLabel();
            }
            popup.insert(newVersionMenu, Math.max(0, popup.getItemCount() - 2));
        });
    }

    class Candidate {
        private final String candidate;
        private volatile List<Version> versions = List.of();
        private final Object commandLock = new Object();
        private long refreshGeneration;
        final Menu candidateMenu;

        Candidate(String candidate, boolean installed) {
            this.candidate = candidate;
            logger.debug("Building menu for : {}", candidate);
            candidateMenu = new Menu(candidate);
            if (installed) {
                addToInstalledCandidatesMenu(candidateMenu);
            } else {
                addToAvailableCandidatesMenu(candidateMenu);
            }
        }

        void refreshMenus() {
            logger.debug("Refreshing menus for: {}", candidate);
            long generation;
            synchronized (this) {
                generation = ++refreshGeneration;
            }
            SDK candidateSDK = new SDK();
            SDK.RefreshResult<Version> result;
            synchronized (commandLock) {
                result = candidateSDK.refreshVersions(candidate);
            }
            synchronized (this) {
                if (generation != refreshGeneration) {
                    return;
                }
                if (result.successful()) {
                    sdkCache.saveVersions(candidate, result.items());
                    setVersions(result.items(), true);
                } else if (result.offline() && !result.items().isEmpty()) {
                    setVersions(mergeVersions(versions, result.items()), true);
                } else {
                    logger.debug("Could not refresh versions for {}; retaining cached list", candidate);
                }
            }
        }

        synchronized void showCachedVersions(List<Version> cachedVersions, boolean scanLocalJDKs) {
            setVersions(cachedVersions, scanLocalJDKs);
        }

        private List<Version> mergeVersions(List<Version> existing, List<Version> refreshed) {
            Map<String, Version> merged = new LinkedHashMap<>();
            existing.forEach(version -> merged.put(version.getIdentifier(), version));
            refreshed.forEach(version -> merged.put(version.getIdentifier(), version));
            return new ArrayList<>(merged.values());
        }

        private void setVersions(List<Version> newVersions, boolean scanLocalJDKs) {
            List<Version> sortedVersions = new ArrayList<>();
            newVersions.stream().filter(e -> e.isInstalled() || e.isLocallyInstalled()).forEach(sortedVersions::add);
            if (scanLocalJDKs && "java".equals(candidate)) {
                Platform.isMac(() -> {
                    logger.debug("Scanning JDK(s) not managed by SDKMAN!");
                    List<NotRegisteredVersion> jdkList = JDKScanner.scan();
                    logger.debug("Found {} JDK(s)", jdkList.size());
                    sortedVersions.addAll(jdkList);
                });
            }
            newVersions.stream().filter(e -> !e.isInstalled() && !e.isLocallyInstalled()).forEach(sortedVersions::add);
            this.versions = sortedVersions;
            invokeLater(() -> {
                candidateMenu.removeAll();
                setRootMenuLabel(candidateMenu);

                for (Version version : versions) {
                    Menu menu = new Menu(toLabel(version));
                    updateMenu(menu, version);
                    candidateMenu.add(menu);
                }
            });
            invokeLater(TaskTray.this::setFlushArchivesMenuLabel);
        }

        private boolean isInstalled() {
            return versions.stream().anyMatch(e -> e.isInstalled() || e.isLocallyInstalled());
        }

        void setRootMenuLabel(Menu menu) {
            // add version string in use
            String label = versions.stream()
                    .filter(Version::isUse).map(e -> withCandidate(e, e.toString()))
                    .findFirst().orElse(candidate);
            logger.debug("setting root label to {}", label);
            invokeLater(() -> menu.setLabel(label));
        }

        Menu find(Menu menu, Version version) {
            for (int i = 0; i < menu.getItemCount(); i++) {
                Menu item = (Menu) menu.getItem(i);
                if (item.getLabel().contains(version.toString())) {
                    return item;
                }
            }
            throw new IllegalStateException("menu not found");
        }

        void setDefault(Version version) {
            execute(() -> {
                logger.debug("Set default: {}", version);
                invalidatePendingRefresh();
                Menu menu = candidateMenu;
                Optional<Version> lastDefault = versions.stream().filter(Version::isUse).findFirst();
                synchronized (commandLock) {
                    sdk.makeDefault(version.getCandidate(), version);
                }

                Version newDefaultVersion = versions.get(versions.indexOf(version));
                newDefaultVersion.setUse(true);
                Menu newDefaultMenu = find(menu, newDefaultVersion);
                invokeLater(() -> {
                    lastDefault.ifPresent(oldDefaultVersion -> {
                        oldDefaultVersion.setUse(false);
                        Menu oldDefaultMenu = find(menu, oldDefaultVersion);
                        updateMenu(oldDefaultMenu, oldDefaultVersion);
                    });
                    updateMenu(newDefaultMenu, newDefaultVersion);
                });
                setRootMenuLabel(menu);
            });
        }

        void installNativeImageCommand(Version version) {
            execute(() -> {
                invalidatePendingRefresh();
                synchronized (commandLock) {
                    GraalUtil.installNativeImageCommand(version);
                }
                refreshMenus();
            });
        }

        private synchronized void invalidatePendingRefresh() {
            refreshGeneration++;
        }

        boolean install(Version version, Object progressId, Consumer<String> progressConsumer) {
            boolean isNotRegisteredJDK = version instanceof NotRegisteredVersion;
            String dialogTitle = isNotRegisteredJDK ? getMessage(Messages.confirmRegisterTitle, version.getCandidate(), version.getIdentifier()) :
                    getMessage(Messages.confirmInstallTitle, version.getCandidate(), version.toString());
            String dialogMessage = isNotRegisteredJDK ? getMessage(Messages.confirmRegisterMessage, version.getCandidate(), version.getIdentifier(), version.getPath()) :
                    getMessage(Messages.confirmInstallMessage, version.getCandidate(), version.toString());
            int response = skipConfirmation ? JOptionPane.OK_OPTION :
                    showConfirmationDialog(thisFrameMakesDialogsAlwaysOnTop, dialogIcon, dialogTitle, dialogMessage);
            if (response != JOptionPane.OK_OPTION) {
                return false;
            }
            execute(() -> {
                invokeLater(() -> updateProgressTooltip(progressId,
                        withCandidate(version, toInstallingLabel(version, "Waiting for start..."))));
                try {
                    logger.debug("Install: {}", version);
                    invalidatePendingRefresh();
                    var wasInstalled = isInstalled();
                    synchronized (commandLock) {
                        sdk.install(version, progressConsumer);
                    }
                    refreshMenus();
                    if (!wasInstalled) {
                        // this candidate wasn't installed. move to installed candidates list
                        Menu candidateRootMenu = candidateMenu;
                        invokeLater(() -> availableCandidatesMenu.remove(candidateRootMenu));
                        addToInstalledCandidatesMenu(candidateRootMenu);
                    }
                } finally {
                    invokeLater(() -> removeProgressTooltip(progressId));
                }
            });
            return true;
        }

        void uninstall(Version version, MenuItem uninstallItem) {
            int response = skipConfirmation ? JOptionPane.OK_OPTION :
                    showConfirmationDialog(thisFrameMakesDialogsAlwaysOnTop, dialogIcon,
                            getMessage(Messages.confirmUninstallTitle, version.getCandidate(), version.toString()),
                            getMessage(Messages.confirmUninstallMessage, version.getCandidate(), version.toString()));
            if (response == JOptionPane.OK_OPTION) {
                invokeLater(() -> uninstallItem.setEnabled(false));
                execute(() -> {
                    logger.debug("Uninstall: {}", version);
                    invalidatePendingRefresh();
                    if (!version.isInstalled() && !version.isLocallyInstalled()) {
                        refreshMenus();
                        if (!isInstalled()) {
                            Menu candidateRootMenu = candidateMenu;
                            invokeLater(() -> popup.remove(candidateRootMenu));
                            addToAvailableCandidatesMenu(candidateRootMenu);
                        }
                        return;
                    }
                    var wasInstalled = isInstalled();
                    synchronized (commandLock) {
                        sdk.uninstall(version);
                    }
                    refreshMenus();
                    if (wasInstalled && !isInstalled()) {
                        // no version of this candidate is installed anymore. move to available candidates list
                        Menu candidateRootMenu = candidateMenu;
                        invokeLater(() -> popup.remove(candidateRootMenu));
                        addToAvailableCandidatesMenu(candidateRootMenu);
                    }
                });
            }
        }

        void addToInstalledCandidatesMenu(Menu menu) {
            invokeLater(() -> {
                // number of installed candidates + Other candidates + SDKMAN version + Shogun version + Quit
                int fixedMenuCount = 4;
                int installedCandidatesEnd = popup.getItemCount() - fixedMenuCount;
                for (int i = 0; i < installedCandidatesEnd; i++) {
                    MenuItem item = popup.getItem(i);
                    if (0 < item.getLabel().compareTo(candidate)) {
                        popup.insert(menu, i);
                        return;
                    }
                }
                popup.insert(menu, Math.max(0, installedCandidatesEnd));
            });
        }

        void addToAvailableCandidatesMenu(Menu menu) {
            boolean added = false;
            for (int i = 0; i < availableCandidatesMenu.getItemCount(); i++) {
                Menu item = (Menu) availableCandidatesMenu.getItem(i);
                if (0 < item.getLabel().compareTo(candidate)) {
                    int index = i;
                    invokeLater(() -> availableCandidatesMenu.insert(menu, index));
                    added = true;
                    break;
                }
            }
            if (!added) {
                invokeLater(() -> availableCandidatesMenu.add(menu));
            }
        }

        // needs to be called inside GUI thread
        private void updateMenu(Menu menu, Version version) {
            menu.setLabel(toLabel(version));
            menu.removeAll();

            if ((version.isInstalled() || version.isLocallyInstalled()) && !version.isUse()) {
                MenuItem menuItem = new MenuItem(getMessage(Messages.makeDefault));
                menuItem.addActionListener(e -> setDefault(version));
                menu.add(menuItem);
            }
            if (version.isInstalled() || version.isLocallyInstalled()) {
                Platform.isMac(() -> {
                    MenuItem openInTerminalMenu = new MenuItem(getMessage(Messages.openInTerminal, version.getIdentifier()));
                    openInTerminalMenu.addActionListener(e -> openInTerminal(version));
                    menu.add(openInTerminalMenu);
                });
            }
            if (version.isDetected() || version.isInstalled() || version.isLocallyInstalled()) {
                MenuItem copyPathMenu = new MenuItem(getMessage(Messages.copyPath));
                copyPathMenu.addActionListener(e -> copyPathToClipboard(version));
                menu.add(copyPathMenu);

                MenuItem revealInFinderMenu = new MenuItem(getMessage(Platform.isMac ? Messages.revealInFinder : Messages.showInExplorer));
                revealInFinderMenu.addActionListener(e -> revealInFinder(version));
                menu.add(revealInFinderMenu);

                if (GraalUtil.isGraal(version) && !GraalUtil.isNativeImageCommandInstalled(version)) {
                    MenuItem installNativeImage = new MenuItem(getMessage(Messages.installNativeImage));
                    installNativeImage.addActionListener(e -> installNativeImageCommand(version));
                    menu.add(installNativeImage);
                }
            }

            if (version.isInstalled() || version.isLocallyInstalled()) {
                MenuItem uninstallItem = new MenuItem(getMessage(version.isLocallyInstalled() ? Messages.unregister : Messages.uninstall));
                uninstallItem.addActionListener(e -> uninstall(version, uninstallItem));
                menu.add(uninstallItem);
            }

            if (!version.isInstalled() && !version.isLocallyInstalled()) {
                MenuItem menuItem = new MenuItem(getMessage(version.isDetected() ? Messages.register : Messages.install));
                menuItem.addActionListener(e -> {
                    Object progressId = new Object();
                    String waitingForStartLabel = toInstallingLabel(version, "Waiting for start...");
                    boolean accepted = install(version, progressId, progress -> {
                        logger.info("Installing {}... Progress: {}", version, progress);
                        invokeLater(() -> {
                            String progressLabel = toInstallingLabel(version, progress);
                            menu.setLabel(withUsePrefix(version, progressLabel));
                            updateProgressTooltip(progressId, withCandidate(version, progressLabel));
                        });
                    });
                    if (accepted) {
                        menuItem.setEnabled(false);
                        menu.setLabel(withUsePrefix(version, waitingForStartLabel));
                    }
                });
                menu.add(menuItem);
            }
        }

    }


    private void openInTerminal(Version version) {
        Platform.isMac(() ->
                SDKLauncher.exec(String.format("osascript -e 'tell application \"Terminal\" to do script \"sdk use %s %s\"';osascript -e 'tell application \"Terminal\" to activate'",
                        version.getCandidate(), version.getIdentifier())));
    }

    private void copyPathToClipboard(Version version) {
        copyPathToClipboard(version.getPath());
    }

    private void copyPathToClipboard(String content) {
        Toolkit kit = Toolkit.getDefaultToolkit();
        Clipboard clip = kit.getSystemClipboard();
        StringSelection ss = new StringSelection(content);
        clip.setContents(ss, ss);
    }

    private void revealInFinder(Version version) {
        revealInFinder(version.getPath());
    }

    private static void revealInFinder(String path) {
        Platform.isMac(() -> {
            ProcessBuilder pb = new ProcessBuilder("open", path);
            try {
                Process process = pb.start();
                process.waitFor();
            } catch (IOException | InterruptedException e) {
                e.printStackTrace();
            }
        });
        Platform.isWindows(() -> {
            try {
                Runtime.getRuntime().exec("cmd /c start " + path);
            } catch (IOException e) {
                logger.error("Failed to open command prompt.", e);
            }
        });
        Platform.isLinux(() -> {
            try {
                Runtime.getRuntime().exec(new String[]{"xdg-open", path});
            } catch (IOException e) {
                logger.error("Failed to open {}", path, e);
            }
        });
    }

    private static String withCandidate(Version version, String label) {
        return version.getCandidate() + " > " + label;
    }

    private static String withUsePrefix(Version version, String label) {
        return (version.isUse() ? ">" : "  ") + label;
    }

    private static String toLabel(Version version) {
        String label = withUsePrefix(version, version.toString());
        if (version.isLocallyInstalled()) {
            label += " (local only)";
        } else if (version.isInstalled()) {
            label += " (installed)";
        } else if (version.isDetected()) {
            label += " (detected)";
        }
        return label;
    }

    private String toInstallingLabel(Version version, String progress) {
        return version.toString() + " (installing, " + progress + ')';
    }

    String getMessage(Messages message, String... values) {
        MessageFormat formatter = new MessageFormat(bundle.getString(message.name()));
        return formatter.format(values);
    }
}
