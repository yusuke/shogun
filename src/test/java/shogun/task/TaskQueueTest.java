package shogun.task;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskQueueTest {
    @Test
    void prioritizesUserActionsAndKeepsBackgroundTasksInOrder() throws InterruptedException {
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
        assertEquals(List.of("user action", "background first", "background second"), executionOrder);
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