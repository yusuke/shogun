package shogun.task;

import io.github.rygel.sparkle4j.Sparkle4jInstance;
import org.slf4j.Logger;
import shogun.logging.LoggerFactory;
import shogun.sdk.Platform;

import java.awt.Component;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class SparkleUpdateService implements AutoCloseable {
    private final static Logger logger = LoggerFactory.getLogger();
    private static final long UPDATE_CHECK_INTERVAL_HOURS = 24;
    private final Sparkle4jInstance updater;
    private final UpdateCheckScheduler updateCheckScheduler;

    SparkleUpdateService(Sparkle4jInstance updater) {
        this(updater, updater == null ? null : new ExecutorUpdateCheckScheduler());
    }

    SparkleUpdateService(Sparkle4jInstance updater, UpdateCheckScheduler updateCheckScheduler) {
        this.updater = updater;
        this.updateCheckScheduler = updateCheckScheduler;
        if (updater != null) {
            if (updateCheckScheduler == null) {
                throw new IllegalArgumentException("An update check scheduler is required when Sparkle4j is enabled.");
            }
            updateCheckScheduler.scheduleAtFixedRate(
                    this::checkForUpdatesPeriodically,
                    UPDATE_CHECK_INTERVAL_HOURS,
                    UPDATE_CHECK_INTERVAL_HOURS,
                    TimeUnit.HOURS
            );
        }
    }

    static SparkleUpdateService create(Component parent) {
        String nativeImageCode = System.getProperty("org.graalvm.nativeimage.imagecode");
        if (!isSupportedRuntime(Platform.isMac, nativeImageCode)) {
            logger.info("Sparkle4j updates are supported only in macOS app bundles.");
            return new SparkleUpdateService(null);
        }
        Optional<Path> appBundle = Optional.empty();
        if (nativeImageCode != null) {
            try {
                appBundle = ProcessHandle.current().info().command()
                        .map(Path::of)
                        .flatMap(SparkleUpdateService::findMacOSAppBundle);
            } catch (RuntimeException e) {
                logger.warn("Could not inspect the native macOS app bundle. Automatic updates are disabled.", e);
            }
            if (appBundle.isEmpty()) {
                logger.warn("Could not locate the native macOS app bundle and updater helper. Automatic updates are disabled.");
                return new SparkleUpdateService(null);
            }
        }
        Optional<SparkleUpdateConfiguration> configuration = SparkleUpdateConfiguration.load();
        if (configuration.isEmpty()) {
            return new SparkleUpdateService(null);
        }
        try {
            SparkleUpdateConfiguration updateConfiguration = configuration.get();
            Sparkle4jInstance updater = appBundle
                    .map(bundle -> updateConfiguration.createUpdater(parent, bundle))
                    .orElseGet(() -> updateConfiguration.createUpdater(parent));
            return new SparkleUpdateService(updater);
        } catch (RuntimeException e) {
            logger.warn("Could not initialize Sparkle4j. Automatic updates are disabled.", e);
            return new SparkleUpdateService(null);
        }
    }

    static boolean isSupportedRuntime(boolean isMac, String nativeImageCode) {
        return isMac && (nativeImageCode == null || "runtime".equals(nativeImageCode));
    }

    static Optional<Path> findMacOSAppBundle(Path executablePath) {
        if (executablePath == null) {
            return Optional.empty();
        }
        Path executable = executablePath.toAbsolutePath().normalize();
        for (Path parent = executable.getParent(); parent != null; parent = parent.getParent()) {
            Path fileName = parent.getFileName();
            if (fileName != null && fileName.toString().endsWith(".app")) {
                Path helper = parent.resolve("Contents").resolve("MacOS").resolve("sparkle4j-updater");
                return Files.isRegularFile(helper) && Files.isExecutable(helper)
                        ? Optional.of(parent)
                        : Optional.empty();
            }
        }
        return Optional.empty();
    }

    boolean isEnabled() {
        return updater != null;
    }

    void checkForUpdates() {
        if (updater != null) {
            updater.checkInBackground();
        }
    }

    private void checkForUpdatesPeriodically() {
        try {
            checkForUpdates();
        } catch (RuntimeException e) {
            logger.warn("Periodic Sparkle4j update check failed.", e);
        }
    }

    @Override
    public void close() {
        if (updateCheckScheduler != null) {
            updateCheckScheduler.close();
        }
        if (updater != null) {
            updater.close();
        }
    }

    interface UpdateCheckScheduler extends AutoCloseable {
        void scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit);

        @Override
        void close();
    }

    private static final class ExecutorUpdateCheckScheduler implements UpdateCheckScheduler {
        private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "shogun-update-check");
            thread.setDaemon(true);
            return thread;
        });

        @Override
        public void scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
            executor.scheduleAtFixedRate(task, initialDelay, period, unit);
        }

        @Override
        public void close() {
            executor.shutdownNow();
        }
    }
}
