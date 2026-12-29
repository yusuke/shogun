package shogun.task;

import io.github.rygel.sparkle4j.Sparkle4jInstance;
import io.github.rygel.sparkle4j.UpdateItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SparkleUpdateServiceTest {
    @Test
    void checkForUpdatesDelegatesToSparkle4j() {
        AtomicInteger checks = new AtomicInteger();
        TestScheduler scheduler = new TestScheduler();
        SparkleUpdateService service = new SparkleUpdateService(new TestUpdater(checks), scheduler);
        try {
            assertTrue(service.isEnabled());
            service.checkForUpdates();
            assertEquals(1, checks.get());
        } finally {
            service.close();
        }
        assertTrue(scheduler.isClosed);
    }

    @Test
    void schedulesChecksEvery24HoursAndStopsWhenClosed() {
        AtomicInteger checks = new AtomicInteger();
        TestScheduler scheduler = new TestScheduler();
        SparkleUpdateService service = new SparkleUpdateService(new TestUpdater(checks), scheduler);

        assertAll(
                () -> assertEquals(24, scheduler.initialDelay),
                () -> assertEquals(24, scheduler.period),
                () -> assertEquals(TimeUnit.HOURS, scheduler.unit),
                () -> assertNotNull(scheduler.task)
        );
        scheduler.task.run();
        assertEquals(1, checks.get());

        service.close();
        assertTrue(scheduler.isClosed);
    }

    @Test
    void periodicChecksContinueAfterAnException() {
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger failuresRemaining = new AtomicInteger(1);
        TestScheduler scheduler = new TestScheduler();
        SparkleUpdateService service = new SparkleUpdateService(
                new TestUpdater(checks, failuresRemaining),
                scheduler
        );
        try {
            scheduler.task.run();
            scheduler.task.run();

            assertEquals(1, checks.get());
        } finally {
            service.close();
        }
    }

    @Test
    void disabledUpdaterDoesNotScheduleChecks() {
        TestScheduler scheduler = new TestScheduler();
        SparkleUpdateService service = new SparkleUpdateService(null, scheduler);
        try {
            assertFalse(service.isEnabled());
            service.checkForUpdates();
            assertNull(scheduler.task);
        } finally {
            service.close();
        }
        assertTrue(scheduler.isClosed);
    }

    @Test
    void updaterIsOnlySupportedInMacOSApps() {
        assertAll(
                () -> assertTrue(SparkleUpdateService.isSupportedRuntime(true, null)),
                () -> assertTrue(SparkleUpdateService.isSupportedRuntime(true, "runtime")),
                () -> assertFalse(SparkleUpdateService.isSupportedRuntime(true, "buildtime")),
                () -> assertFalse(SparkleUpdateService.isSupportedRuntime(false, null))
        );
    }

    @Test
    void locatesNativeImageAppBundleOnlyWhenSparkleHelperIsPresent(@TempDir Path tempDirectory) throws IOException {
        Path appBundle = tempDirectory.resolve("Shogun.app");
        Path executable = appBundle.resolve("Contents/MacOS/Shogun");
        Path helper = appBundle.resolve("Contents/MacOS/sparkle4j-updater");
        Files.createDirectories(executable.getParent());

        assertTrue(SparkleUpdateService.findMacOSAppBundle(executable).isEmpty());
        Files.createFile(helper);
        assertTrue(helper.toFile().setExecutable(true, false));

        assertEquals(Optional.of(appBundle.toAbsolutePath().normalize()),
                SparkleUpdateService.findMacOSAppBundle(executable));
    }

    private static final class TestUpdater implements Sparkle4jInstance {
        private final AtomicInteger checks;
        private final AtomicInteger failuresRemaining;

        private TestUpdater(AtomicInteger checks) {
            this(checks, new AtomicInteger());
        }

        private TestUpdater(AtomicInteger checks, AtomicInteger failuresRemaining) {
            this.checks = checks;
            this.failuresRemaining = failuresRemaining;
        }

        @Override
        public void checkInBackground() {
            if (failuresRemaining.getAndUpdate(remaining -> Math.max(0, remaining - 1)) > 0) {
                throw new IllegalStateException("Test update check failure.");
            }
            checks.incrementAndGet();
        }

        @Override
        public Optional<UpdateItem> checkNow() throws IOException {
            return Optional.empty();
        }

        @Override
        public void applyUpdate(UpdateItem item) {
        }

        @Override
        public void skipVersion(String version) {
        }

        @Override
        public void close() {
        }
    }

    private static final class TestScheduler implements SparkleUpdateService.UpdateCheckScheduler {
        private Runnable task;
        private long initialDelay;
        private long period;
        private TimeUnit unit;
        private boolean isClosed;

        @Override
        public void scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
            this.task = task;
            this.initialDelay = initialDelay;
            this.period = period;
            this.unit = unit;
        }

        @Override
        public void close() {
            isClosed = true;
        }
    }
}
