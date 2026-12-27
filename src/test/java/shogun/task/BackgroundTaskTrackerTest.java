package shogun.task;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackgroundTaskTrackerTest {
    @Test
    void notifiesOnlyWhileTaskRunsAndAlwaysNotifiesOnFailure() {
        List<BackgroundTaskTracker.Event> events = new ArrayList<>();
        BackgroundTaskTracker tracker = new BackgroundTaskTracker(events::add);
        Runnable task = tracker.track("Refresh versions", () -> {
            throw new IllegalStateException("task failed");
        });

        assertTrue(events.isEmpty());
        assertThrows(IllegalStateException.class, task::run);

        assertEquals(2, events.size());
        assertTrue(events.get(0).started());
        assertEquals(events.get(0).task(), events.get(1).task());
        assertFalse(events.get(1).started());
    }

    @Test
    void assignsDistinctIdsToConcurrentTasksWithSameLabel() throws InterruptedException {
        List<BackgroundTaskTracker.Event> events = Collections.synchronizedList(new ArrayList<>());
        BackgroundTaskTracker tracker = new BackgroundTaskTracker(events::add);
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        Runnable first = tracker.track("Refresh versions", () -> await(started, release));
        Runnable second = tracker.track("Refresh versions", () -> await(started, release));
        Thread firstThread = new Thread(first);
        Thread secondThread = new Thread(second);

        firstThread.start();
        secondThread.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            List<Long> runningIds = events.stream()
                    .filter(BackgroundTaskTracker.Event::started)
                    .map(event -> event.task().id())
                    .toList();
            assertEquals(2, runningIds.stream().distinct().count());
        } finally {
            release.countDown();
            firstThread.join(TimeUnit.SECONDS.toMillis(5));
            secondThread.join(TimeUnit.SECONDS.toMillis(5));
        }

        assertEquals(4, events.size());
        assertEquals(2, events.stream().filter(event -> !event.started()).count());
    }

    private static void await(CountDownLatch started, CountDownLatch release) {
        started.countDown();
        try {
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for the test to release the task");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
