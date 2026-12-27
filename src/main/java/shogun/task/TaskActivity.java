package shogun.task;

import java.util.concurrent.TimeUnit;

class TaskActivity {
    private int activeTasks;

    synchronized Runnable track(Runnable task) {
        activeTasks++;
        notifyAll();
        return () -> {
            try {
                task.run();
            } finally {
                synchronized (TaskActivity.this) {
                    activeTasks--;
                    if (activeTasks == 0) {
                        notifyAll();
                    }
                }
            }
        };
    }

    synchronized boolean isActive() {
        return activeTasks > 0;
    }

    synchronized void awaitActive() throws InterruptedException {
        while (activeTasks == 0) {
            wait();
        }
    }

    synchronized boolean awaitIdle(long timeout, TimeUnit unit) throws InterruptedException {
        long remainingNanos = unit.toNanos(timeout);
        long lastCheck = System.nanoTime();
        while (activeTasks > 0) {
            if (remainingNanos <= 0) {
                return false;
            }
            long millis = TimeUnit.NANOSECONDS.toMillis(remainingNanos);
            int nanos = (int) (remainingNanos - TimeUnit.MILLISECONDS.toNanos(millis));
            wait(millis, nanos);
            long now = System.nanoTime();
            remainingNanos -= now - lastCheck;
            lastCheck = now;
        }
        return true;
    }

    synchronized void runIfActive(Runnable runnable) {
        if (activeTasks > 0) {
            runnable.run();
        }
    }

    synchronized void runIfIdle(Runnable runnable) {
        if (activeTasks == 0) {
            runnable.run();
        }
    }
}