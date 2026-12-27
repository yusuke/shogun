package shogun.task;

import java.util.concurrent.TimeUnit;

class TaskActivity {
    private int activeTasks;
    private int activeAnimatedTasks;
    private final ThreadLocal<Boolean> animationContext = new ThreadLocal<>();

    synchronized Runnable track(Runnable task) {
        Boolean currentAnimation = animationContext.get();
        return track(task, currentAnimation == null || currentAnimation);
    }

    synchronized Runnable track(Runnable task, boolean animate) {
        activeTasks++;
        if (animate) {
            activeAnimatedTasks++;
        }
        notifyAll();
        return () -> {
            Boolean previousAnimation = animationContext.get();
            animationContext.set(animate);
            try {
                task.run();
            } finally {
                if (previousAnimation == null) {
                    animationContext.remove();
                } else {
                    animationContext.set(previousAnimation);
                }
                synchronized (TaskActivity.this) {
                    activeTasks--;
                    if (animate) {
                        activeAnimatedTasks--;
                    }
                    if (activeTasks == 0 || activeAnimatedTasks == 0) {
                        notifyAll();
                    }
                }
            }
        };
    }

    synchronized boolean isActive() {
        return activeAnimatedTasks > 0;
    }

    synchronized void awaitActive() throws InterruptedException {
        while (activeAnimatedTasks == 0) {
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
        if (activeAnimatedTasks > 0) {
            runnable.run();
        }
    }

    synchronized void runIfIdle(Runnable runnable) {
        if (activeAnimatedTasks == 0) {
            runnable.run();
        }
    }
}