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
    private SystemTray tray;
    private TrayIcon icon;
    // for the test purpose, set true to skip confirmation dialogs
    boolean skipConfirmation = false;
    final PopupMenu popup = new PopupMenu();
    final Menu availableCandidatesMenu = new Menu(getMessage(Messages.availableCandidates));
    MenuItem versionMenu = new Menu();
    private final MenuItem shogunVersionMenu = new MenuItem("Shogun " + SDK.SHOGUN_VERSION);
    private final MenuItem flushArchivesMenu = new MenuItem();
    private MenuItem updateMenu = new MenuItem(getMessage(Messages.updateSDKMan));

    private final MenuItem quitMenu = new MenuItem(getMessage(Messages.quit));

    private final Frame thisFrameMakesDialogsAlwaysOnTop = new Frame();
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
        flushArchivesMenu.addActionListener(e -> flushArchivesClicked());
        shogunVersionMenu.setEnabled(false);
        invokeLater(() -> {
            popup.add(availableCandidatesMenu);
            popup.add(shogunVersionMenu);
            quitMenu.addActionListener(e -> quit());
            popup.add(quitMenu);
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

    private void executeInBackground(Runnable runnable) {
        taskQueue.executeInBackground(taskActivity.track(() -> {
            try {
                runnable.run();
            } catch (Exception e) {
                logger.error("Exception in execute", e);
            }
        }));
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
        if (sdk.isUpdateAvailable()) {
            execute(() -> {
                sdk.updateSDKMAN();
                initializeMenuItems();
            });
        }
    }


    private void flushArchivesClicked() {
        execute(() -> {
            sdk.flushArchives();
            invokeLater(this::setFlushArchivesMenuLabel);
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
            icon = new TrayIcon(animatedDuke.get(0), "Shogun", popup);
            icon.setImageAutoSize(true);
            try {
                tray.add(icon);
            } catch (AWTException e) {
                quit();
            }
        });
        duke.start();
        execute(this::initializeMenuItems);
    }

    private void quit() {
        invokeLater(() -> tray.remove(icon));
        System.exit(0);
    }

    private final Map<String, Candidate> candidateMap = new HashMap<>();

    private synchronized void initializeMenuItems() {
        logger.debug("Initializing menu items.");
        initializeVersionMenu();

        List<String> installedCandidates = new ArrayList<>();
        if (sdk.isInstalled()) {
            sdk.getInstalledCandidates()
                    .forEach(e -> {
                        logger.debug("Installed candidate: {}", e);
                        installedCandidates.add(e);
                        candidateMap.computeIfAbsent(e, e2 -> new Candidate(e, true));
                    });
        }
        if (!sdk.isOffline()) {
            logger.debug("Offline mode.");
            // list available candidates
            sdk.listCandidates().stream()
                    .filter(e -> !installedCandidates.contains(e))
                    .forEach(e -> {
                        logger.debug("Available candidate: {}", e);
                        installedCandidates.add(e);
                        candidateMap.computeIfAbsent(e, e2 -> new Candidate(e, false));
                    });
        }
        installedCandidates.forEach(e -> executeInBackground(() -> candidateMap.get(e).refreshMenus()));
    }

    private void initializeVersionMenu() {
        invokeLater(() -> popup.remove(versionMenu));
        if (sdk.isInstalled()) {
            Menu newVersionMenu = new Menu();
            String label = sdk.getVersion();
            if (sdk.isOffline()) {
                label += " (" + getMessage(Messages.offline) + ")";
            }
            if (sdk.isUpdateAvailable()) {
                label += " (" + getMessage(Messages.updateAvailable) + ")";
                updateMenu.addActionListener(e -> updateSDK());
                newVersionMenu.add(updateMenu);
            }
            newVersionMenu.setLabel(label);

            MenuItem refreshMenu = new MenuItem(getMessage(Messages.refresh));
            refreshMenu.addActionListener(e -> refreshMenuClicked());
            newVersionMenu.add(refreshMenu);

            setFlushArchivesMenuLabel();
            newVersionMenu.add(flushArchivesMenu);

            versionMenu = newVersionMenu;
        } else {
            versionMenu = new MenuItem(getMessage(Messages.installSDKMan));
            versionMenu.addActionListener(e -> installSDK());
        }

        invokeLater(() -> popup.insert(versionMenu, popup.getItemCount() - 2));
    }

    class Candidate {
        private final String candidate;
        private List<Version> versions;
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
            this.versions = sdk.list(candidate);
            List<Version> sortedVersions = new ArrayList<>();
            versions.stream().filter(e -> e.isInstalled() || e.isLocallyInstalled()).forEach(sortedVersions::add);
            if ("java".equals(candidate)) {
                Platform.isMac(() -> {
                    logger.debug("Scanning JDK(s) not managed by SDKMAN!");
                    List<NotRegisteredVersion> jdkList = JDKScanner.scan();
                    logger.debug("Found {} JDK(s)", jdkList.size());
                    sortedVersions.addAll(jdkList);
                });
            }
            versions.stream().filter(e -> !e.isInstalled() && !e.isLocallyInstalled()).forEach(sortedVersions::add);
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
            setFlushArchivesMenuLabel();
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
                Menu menu = candidateMenu;
                Optional<Version> lastDefault = versions.stream().filter(Version::isUse).findFirst();
                sdk.makeDefault(version.getCandidate(), version);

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
                GraalUtil.installNativeImageCommand(version);
                refreshMenus();
            });
        }

        void install(Version version, Consumer<String> progressConsumer, Runnable onFinished) {
            boolean isNotRegisteredJDK = version instanceof NotRegisteredVersion;
            String dialogTitle = isNotRegisteredJDK ? getMessage(Messages.confirmRegisterTitle, version.getCandidate(), version.getIdentifier()) :
                    getMessage(Messages.confirmInstallTitle, version.getCandidate(), version.toString());
            String dialogMessage = isNotRegisteredJDK ? getMessage(Messages.confirmRegisterMessage, version.getCandidate(), version.getIdentifier(), version.getPath()) :
                    getMessage(Messages.confirmInstallMessage, version.getCandidate(), version.toString());
            int response = skipConfirmation ? JOptionPane.OK_OPTION :
                    showConfirmationDialog(thisFrameMakesDialogsAlwaysOnTop, dialogIcon, dialogTitle, dialogMessage);
            if (response == JOptionPane.OK_OPTION) {
                execute(() -> {
                    logger.debug("Install: {}", version);
                    var wasInstalled = isInstalled();
                    sdk.install(version, progressConsumer);
                    onFinished.run();
                    refreshMenus();
                    if (!wasInstalled) {
                        // this candidate wasn't installed. move to installed candidates list
                        Menu candidateRootMenu = candidateMenu;
                        invokeLater(() -> availableCandidatesMenu.remove(candidateRootMenu));
                        addToInstalledCandidatesMenu(candidateRootMenu);
                    }
                });
            }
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
                    sdk.uninstall(version);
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
            boolean added = false;
            // number of installed candidates + Other candidates + SDKMAN version + Shogun version + Quit
            int menuCount = 4;
            for (int i = 0; i < popup.getItemCount() - menuCount; i++) {
                MenuItem item = popup.getItem(i);
                if (0 < item.getLabel().compareTo(candidate)) {
                    int index = i;
                    invokeLater(() -> popup.insert(menu, index));
                    added = true;
                    break;
                }
            }
            if (!added) {
                // last item in installed candidates items
                invokeLater(() -> popup.insert(menu, popup.getItemCount() - menuCount));
            }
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
                    menuItem.setEnabled(false);
                    MenuItem installingLabel = new MenuItem();
                    installingLabel.setEnabled(false);
                    popup.add(installingLabel);

                    String waitingForStartLabel = toInstallingLabel(version, "Waiting for start...");
                    menu.setLabel(withUsePrefix(version, waitingForStartLabel));
                    installingLabel.setLabel(withCandidate(version, waitingForStartLabel));
                    install(version, progress -> {
                        logger.info("Installing {}... Progress: {}", version, progress);
                        invokeLater(() -> {
                            String progressLabel = toInstallingLabel(version, progress);
                            menu.setLabel(withUsePrefix(version, progressLabel));
                            installingLabel.setLabel(withCandidate(version, progressLabel));
                        });
                    }, () -> invokeLater(() -> popup.remove(installingLabel)));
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
