package shogun.task;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import shogun.TestEnvironment;
import shogun.sdk.SDK;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@Tag("integration")
class TaskTrayTest {
    private TaskTray taskTray;
    private Path dummyJDK;
    private List<String> toBeUninstalled = new ArrayList<>();
    private String candidateStr;

    @BeforeAll
    static void setUp() {
        TestEnvironment.initialize();
    }

    @Test
    void showTray() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        SDK sdk = new SDK();
        sdk.list("java");
        assumeFalse(sdk.isOffline());
        String dummyJDKVersion = "15.1";
        String dummyJDKVendor = "AdoptOpenJDK";
        dummyJDK = createDummyJDK(dummyJDKVendor, dummyJDKVersion);

        taskTray = new TaskTray();
        taskTray.skipConfirmation = true;
        taskTray.show();
        waitForTaskToFinish();
        Element rootMenu = $(taskTray.popup);
        Element availableCandidates = $(taskTray.availableCandidatesMenu);

        List<String> installedCandidates = sdk.getInstalledCandidates();
        // number of installed candidates + Other candidates + SDKMAN version + Shogun version + Quit
        int menuCount = 4;

        assertEquals(installedCandidates.size() + menuCount, rootMenu.getItemCount(), "showing all installed candidates");
        List<String> strings = sdk.listCandidates();
        int numberOfAvailableCandidates = strings.size() - installedCandidates.size();
        assertEquals(numberOfAvailableCandidates, availableCandidates.getItemCount(), "showing all available candidates");
        System.out.println("Initialization finished");
        rootMenu.dumpLabels();

        int numberOfAvailableVersions = rootMenu.getItem(0).getItemCount();

        Element javaMenu;
        javaMenu = rootMenu.findMenuContains("java");
        if (javaMenu == null) {
            availableCandidates.findMenuContains("java");
        }
        assertNotNull(javaMenu);
        long numberOfUnregisteredJDKs = javaMenu.countMenuContains(taskTray.getMessage(Messages.notRegistered));
        if (0 < numberOfUnregisteredJDKs) {
            Element dummyJDKMenu = javaMenu.findMenuContains(dummyJDKVersion);
            // not registered java menu has "copy to clipboard", "reveal in finder", "register" menuItems
            assertEquals(3, dummyJDKMenu.getItemCount());
            // register the JDK
            dummyJDKMenu.getLast().click();
            waitForTaskToFinish();

            Element javaMenu2;
            javaMenu2 = rootMenu.findMenuContains("java");
            if (javaMenu2 == null) {
                availableCandidates.findMenuContains("java");
            }
            assertNotNull(javaMenu2);
            // number of unregistered java decreased
            assertEquals(numberOfUnregisteredJDKs - 1, javaMenu.countMenuContains(taskTray.getMessage(Messages.notRegistered)));
            Element dummyJDKMenu2 = javaMenu.findMenuContains(dummyJDKVersion);
            // uninstall the jdk
            dummyJDKMenu2.getLast().click();
            waitForTaskToFinish();
        }

        int popupItemCount = rootMenu.getItemCount();
        int availableItemCount = availableCandidates.getItemCount();
        // install 1 available candidate
        Element firstAvailable = availableCandidates.getItem(0);
        candidateStr = firstAvailable.getLabel();
        Element firstAvailableVersionMenu = firstAvailable.getItem(0);
        String candidateVersion = firstAvailableVersionMenu.getLabel().trim();
        toBeUninstalled.add(candidateVersion);
        Element installMenu = firstAvailableVersionMenu.getLast();
        // install the version
        assertEquals(taskTray.getMessage(Messages.install), installMenu.getLabel());
        System.out.printf("Installing %s:%s%n", candidateStr, candidateVersion);
        rootMenu.dumpLabels();

        installMenu.click();
        waitForTaskToFinish();

        System.out.printf("Finished %s:%s installation%n", candidateStr, candidateVersion);
        rootMenu.dumpLabels();
        assertEquals(popupItemCount + 1, rootMenu.getItemCount());
        assertEquals(availableItemCount - 1, availableCandidates.getItemCount());

        Element installedCandidate = rootMenu.findMenuContains(candidateStr);
        // ensure that the installed version is marked as default
        Element makeDefaultMenu = rootMenu.findMenuContains(candidateStr).findMenuContains(candidateVersion).findMenu(Messages.makeDefault);
        if (makeDefaultMenu != null) {
            makeDefaultMenu.click();
            waitForTaskToFinish();
        }

        Element secondVersion = installedCandidate.getLast();
        assertNotNull(installedCandidate);

        String thirdVersionLabel = secondVersion.getLabel().trim();
        toBeUninstalled.add(thirdVersionLabel);
        Element thirdVersionInstallMenu = secondVersion.findMenu(Messages.install);
        thirdVersionInstallMenu.click();
        waitForTaskToFinish();
        // make the third version default
        rootMenu.findMenuContains(candidateStr).findMenuContains(thirdVersionLabel).findMenu(Messages.makeDefault).click();
        waitForTaskToFinish();

        List<String> labels = rootMenu.findMenuContains(candidateStr).labels();
        // only 1 version is marked as default
        assertEquals(1, labels.stream().filter(e -> e.contains(">")).count());

        // test all installed versions are listed on top
        boolean installed = true;
        for (String label : labels) {
            System.out.println(label);
            if (installed && label.contains("installed")) {
                continue;
            }
            if (installed && !label.contains("installed")) {
                installed = false;
            }
            if (!installed && label.contains("installed")) {
                fail("version that is marked as installed it not listed on top");
            }
        }

        Element candidateVersionToBeUninstalledMenu = installedCandidate.getItem(0);
        Element uninstallMenu = candidateVersionToBeUninstalledMenu.getLast();
        assertEquals(taskTray.getMessage(Messages.uninstall), uninstallMenu.getLabel());

        System.out.printf("Uninstalling %s%n", candidateVersionToBeUninstalledMenu.getLabel());
        rootMenu.dumpLabels();
        uninstallMenu.click();
        waitForTaskToFinish();

        // wait for EventQueue to update menu items
        System.out.printf("Uninstalled %s%n", candidateVersionToBeUninstalledMenu.getLabel());
        rootMenu.dumpLabels();
        assertEquals(popupItemCount + 1, rootMenu.getItemCount());
        assertEquals(availableItemCount - 1, availableCandidates.getItemCount());

        rootMenu.findMenuContains(candidateStr).findMenuContains(thirdVersionLabel).findMenu(Messages.uninstall).click();
        waitForTaskToFinish();
        assertEquals(popupItemCount, rootMenu.getItemCount());
        assertEquals(availableItemCount, availableCandidates.getItemCount());

        // uninstalled version is archived
        Element uninstalledVersionMenu = availableCandidates.getItem(0).getItem(0);
        // menu has install  menu item
        assertNotNull(uninstalledVersionMenu.findMenu(Messages.install));

        // click refresh menu
        $(taskTray.versionMenu).findMenu(Messages.refresh).click();
        waitForTaskToFinish();
        assertEquals(installedCandidates.size() + menuCount, rootMenu.getItemCount(), "showing all installed candidates");
        assertEquals(numberOfAvailableCandidates, availableCandidates.getItemCount(), "showing all available candidates");
        assertEquals(numberOfAvailableVersions, rootMenu.getItem(0).getItemCount());


    }

    @Test
    void runningTasksAndInstallProgressUseToolTip() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        taskTray = new TaskTray();
        waitForEventQueue();
        taskTray.initializeVersionMenu();
        waitForEventQueue();

        Object existingProgressId = new Object();
        EventQueue.invokeAndWait(() -> taskTray.updateProgressTooltip(existingProgressId, "Preparing tray"));
        TrayIcon[] icon = {null};
        EventQueue.invokeAndWait(() -> icon[0] = taskTray.createTrayIcon());
        assertEquals("Shogun\nPreparing tray", icon[0].getToolTip());
        EventQueue.invokeAndWait(() -> taskTray.removeProgressTooltip(existingProgressId));
        assertEquals("Shogun", icon[0].getToolTip());
        verifyBackgroundTaskToolTip($(taskTray.popup), icon[0]);
    }

    private void waitForTaskToFinish() throws InterruptedException {
        assertTrue(taskTray.waitForActionToFinish(5, TimeUnit.MINUTES), "Timed out while waiting for TaskTray work");
    }

    private void verifyBackgroundTaskToolTip(Element rootMenu, TrayIcon icon) throws Exception {
        String label = "Background task test";
        String progressLabel = "java > test (installing, 1%)";
        Object progressId = new Object();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Menu[] orderingCandidateMenu = {null};
        String[] tooltipAfterTask = {null};
        EventQueue.invokeAndWait(() -> taskTray.updateProgressTooltip(progressId, progressLabel));
        taskTray.executeInBackground(label, () -> {
            started.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting for the test to release the background task");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        });

        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            waitForEventQueue();
            assertEquals("Shogun\n" + progressLabel + "\n" + label, icon.getToolTip());
            assertTransientMenuItemsAbsent(rootMenu, progressLabel, label);

            taskTray.initializeVersionMenu();
            waitForEventQueue();
            assertTransientMenuItemsAbsent(rootMenu, progressLabel, label);
            assertEquals("Shogun\n" + progressLabel + "\n" + label, icon.getToolTip());

            orderingCandidateMenu[0] = taskTray.new Candidate("~~~shogun-ordering-test", true).candidateMenu;
            waitForEventQueue();
            List<String> labels = rootMenu.labels();
            assertTrue(labels.indexOf(orderingCandidateMenu[0].getLabel()) < labels.indexOf(taskTray.availableCandidatesMenu.getLabel()));
            assertEquals(labels.size() - 1, labels.indexOf(taskTray.getMessage(Messages.quit)));
            assertTransientMenuItemsAbsent(rootMenu, progressLabel, label);
        } finally {
            release.countDown();
            waitForTaskToFinish();
            tooltipAfterTask[0] = icon.getToolTip();
            Menu candidateMenu = orderingCandidateMenu[0];
            EventQueue.invokeAndWait(() -> {
                taskTray.removeProgressTooltip(progressId);
                if (candidateMenu != null) {
                    taskTray.popup.remove(candidateMenu);
                }
            });
        }

        assertEquals("Shogun\n" + progressLabel, tooltipAfterTask[0]);
        assertEquals("Shogun", icon.getToolTip());
        assertTransientMenuItemsAbsent(rootMenu, progressLabel, label);
    }

    private void waitForEventQueue() throws InterruptedException {
        CountDownLatch menuUpdated = new CountDownLatch(1);
        EventQueue.invokeLater(menuUpdated::countDown);
        assertTrue(menuUpdated.await(5, TimeUnit.SECONDS));
    }

    private void assertTransientMenuItemsAbsent(Element rootMenu, String progressLabel, String taskLabel) {
        List<String> labels = rootMenu.labels();
        assertFalse(labels.contains(progressLabel));
        assertFalse(labels.contains(taskLabel));
        assertEquals(labels.size() - 1, labels.indexOf(taskTray.getMessage(Messages.quit)));
    }

    @AfterEach
    void finish() throws IOException {
        for (String versionStr : toBeUninstalled) {
            System.out.printf("Uninstalling %s:%s in finally block%n", candidateStr, versionStr);
            // ensure the version is uninstalled
            SDK.runSDK("uninstall " + candidateStr + " " + versionStr);
        }
        if (dummyJDK != null) {
            //noinspection ResultOfMethodCallIgnored
            Files.walk(dummyJDK)
                    .sorted(Comparator.reverseOrder())
                    .map(Path::toFile)
                    .forEach(File::delete);
        }
    }

    Element $(Menu menu) {
        return new Element(menu);
    }

    Element $(MenuItem menuItem) {
        return new Element((Menu) menuItem);
    }

    class Element {
        private MenuItem menu;

        Element(Menu menu) {
            this.menu = menu;
        }

        void dumpLabels() {
            for (int i = 0; i < getMenu().getItemCount(); i++) {
                System.out.println(i + ":" + getMenu().getItem(i).getLabel());
            }
        }

        long countMenuContains(String label) {
            return labels().stream().filter(e -> e.contains(label)).count();

        }

        Element(MenuItem item) {
            this.menu = item;
        }

        int getItemCount() {
            return getMenu().getItemCount();
        }

        Element getItem(@SuppressWarnings("SameParameterValue") int i) {
            try {
                return new Element(getMenu().getItem(i));
            } catch (ArrayIndexOutOfBoundsException e) {
                System.out.println("index:" + i + " not found.");
                labels().forEach(System.out::println);
                throw e;
            }
        }

        Element getLast() {
            return new Element(getMenu().getItem(getMenu().getItemCount() - 1));
        }

        private Menu getMenu() {
            return (Menu) menu;
        }

        Element findMenuContains(String label) {
            for (int i = 0; i < getMenu().getItemCount(); i++) {
                MenuItem menuItem = getMenu().getItem(i);
                if (menuItem.getLabel().contains(label)) {
                    return new Element(menuItem);
                }
            }
            System.out.println("label:" + label + " not found.");
            labels().forEach(System.out::println);
            return null;
        }

        Element findMenu(Messages message) {
            return findMenuContains(taskTray.getMessage(message).replaceAll("\\{[0-9]+}", ""));
        }

        String getLabel() {
            return menu.getLabel();
        }

        void click() {
            for (ActionListener actionListener : menu.getActionListeners()) {
                actionListener.actionPerformed(new ActionEvent(TaskTrayTest.class, 0, "dummy"));
            }
        }

        List<String> labels() {
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < getMenu().getItemCount(); i++) {
                labels.add(getMenu().getItem(i).getLabel());
            }
            return labels;
        }
    }


    @NotNull
    private static Path createDummyJDK(String dummyVendor, String version) throws IOException {
        long time = System.currentTimeMillis();
        Path dummyJDKHome = TestEnvironment.getJdkScanDirs().get(2).resolve("shogun_dummyJDK" + time);
        Path bin = dummyJDKHome.resolve("Contents/Home/bin");
        Path dummyJava = bin.resolve("java");
        List<String> strings = Arrays.asList("#!/bin/sh",
                "echo openjdk version \\\"11.0.3\\\" 2019-04-16",
                String.format("echo OpenJDK Runtime Environment %s \\(build %s\\)", dummyVendor, version),
                String.format("echo OpenJDK 64-Bit Server VM %s \\(build %s, mixed mode\\)", dummyVendor, version));
        if (bin.toFile().mkdirs()) {
            Files.write(dummyJava, strings);
        } else {
            System.out.println("failed" + bin.toFile());
        }
        //noinspection ResultOfMethodCallIgnored
        dummyJava.toFile().setExecutable(true);
        return dummyJDKHome;
    }

}