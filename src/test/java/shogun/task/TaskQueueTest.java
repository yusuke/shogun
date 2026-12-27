package shogun.task;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskQueueTest {
    @Test
    void prioritizesUserActionsOverBackgroundTasks() throws InterruptedException {
        TaskQueue taskQueue = new TaskQueue();
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        CountDownLatch queuedTasksFinished = new CountDownLatch(3);
        List<String> executionOrder = Collections.synchronizedList(new ArrayList<>());

        taskQueue.execute(() -> {
            workerStarted.countDown();
            await(releaseWorker);
        });
        assertTrue(workerStarted.await(5, TimeUnit.SECONDS));

        taskQueue.executeInBackground(() -> record("background first", executionOrder, queuedTasksFinished));
        taskQueue.executeInBackground(() -> record("background second", executionOrder, queuedTasksFinished));
        taskQueue.execute(() -> record("user action", executionOrder, queuedTasksFinished));

        releaseWorker.countDown();
        assertTrue(queuedTasksFinished.await(5, TimeUnit.SECONDS));
        assertEquals("user action", executionOrder.get(0));
        assertEquals(Set.of("user action", "background first", "background second"), new HashSet<>(executionOrder));
    }

    @Test
    void runsBackgroundTasksInParallel() throws InterruptedException {
        TaskQueue taskQueue = new TaskQueue();
        CountDownLatch tasksStarted = new CountDownLatch(2);
        CountDownLatch releaseTasks = new CountDownLatch(1);

        taskQueue.executeInBackground(() -> {
            tasksStarted.countDown();
            await(releaseTasks);
        });
        taskQueue.executeInBackground(() -> {
            tasksStarted.countDown();
            await(releaseTasks);
        });

        try {
            assertTrue(tasksStarted.await(5, TimeUnit.SECONDS));
        } finally {
            releaseTasks.countDown();
        }
    }

    private static void record(String task, List<String> executionOrder, CountDownLatch finished) {
        executionOrder.add(task);
        finished.countDown();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for the worker to be released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}