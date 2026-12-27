package shogun.task;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskActivityTest {
    @Test
    void remainsActiveUntilAllTrackedTasksFinish() {
        TaskActivity taskActivity = new TaskActivity();
        Runnable firstTask = taskActivity.track(() -> {
        });
        Runnable secondTask = taskActivity.track(() -> {
        });

        assertTrue(taskActivity.isActive());

        firstTask.run();
        assertTrue(taskActivity.isActive());

        secondTask.run();
        assertFalse(taskActivity.isActive());
    }

    @Test
    void becomesIdleWhenTrackedTaskThrows() {
        TaskActivity taskActivity = new TaskActivity();
        Runnable task = taskActivity.track(() -> {
            throw new IllegalStateException("task failed");
        });

        assertThrows(IllegalStateException.class, task::run);

        assertFalse(taskActivity.isActive());
    }

    @Test
    void becomesIdleWhenTrackedTaskThrowsError() {
        TaskActivity taskActivity = new TaskActivity();
        Runnable task = taskActivity.track(() -> {
            throw new AssertionError("task failed");
        });

        assertThrows(AssertionError.class, task::run);

        assertFalse(taskActivity.isActive());
    }

    @Test
    void waitingForActivityResumesAndCanWaitForIdle() throws InterruptedException {
        TaskActivity taskActivity = new TaskActivity();
        CountDownLatch waiterStarted = new CountDownLatch(1);
        CountDownLatch activityObserved = new CountDownLatch(1);
        CountDownLatch idleObserved = new CountDownLatch(1);
        AtomicBoolean idle = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            waiterStarted.countDown();
            try {
                taskActivity.awaitActive();
                activityObserved.countDown();
                idle.set(taskActivity.awaitIdle(5, TimeUnit.SECONDS));
                idleObserved.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        waiter.setDaemon(true);
        waiter.start();
        assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));

        Runnable task = taskActivity.track(() -> {
        });
        assertTrue(activityObserved.await(5, TimeUnit.SECONDS));

        task.run();

        assertTrue(idleObserved.await(5, TimeUnit.SECONDS));
        assertTrue(idle.get());
    }

    @Test
    void awaitIdleTimesOutWhileTasksAreActive() throws InterruptedException {
        TaskActivity taskActivity = new TaskActivity();
        Runnable task = taskActivity.track(() -> {
        });

        assertFalse(taskActivity.awaitIdle(10, TimeUnit.MILLISECONDS));

        task.run();
        assertTrue(taskActivity.awaitIdle(1, TimeUnit.SECONDS));
    }
}