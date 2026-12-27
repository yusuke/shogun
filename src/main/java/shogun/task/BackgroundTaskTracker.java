package shogun.task;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

final class BackgroundTaskTracker {
    private final AtomicLong taskIds = new AtomicLong();
    private final Consumer<Event> listener;

    BackgroundTaskTracker(Consumer<Event> listener) {
        this.listener = listener;
    }

    Runnable track(String label, Runnable task) {
        Task trackedTask = new Task(taskIds.getAndIncrement(), label);
        return () -> {
            listener.accept(new Event(trackedTask, true));
            try {
                task.run();
            } finally {
                listener.accept(new Event(trackedTask, false));
            }
        };
    }

    record Task(long id, String label) {
    }

    record Event(Task task, boolean started) {
    }
}
