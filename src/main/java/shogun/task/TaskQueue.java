package shogun.task;

import java.util.concurrent.PriorityBlockingQueue;

class TaskQueue {
    private static final int USER_ACTION_PRIORITY = 0;
    private static final int BACKGROUND_PRIORITY = 1;

    private final PriorityBlockingQueue<QueuedTask> tasks = new PriorityBlockingQueue<>();
    private final Thread workerThread;
    private long taskOrder;

    TaskQueue() {
        workerThread = new Thread(this::runTasks, "Shogun Execute Thread[0]");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    void execute(Runnable task) {
        enqueue(USER_ACTION_PRIORITY, task);
    }

    void executeInBackground(Runnable task) {
        enqueue(BACKGROUND_PRIORITY, task);
    }

    private synchronized void enqueue(int priority, Runnable task) {
        tasks.add(new QueuedTask(priority, taskOrder++, task));
    }

    boolean isWorkerThread() {
        return Thread.currentThread() == workerThread;
    }

    private void runTasks() {
        while (true) {
            try {
                tasks.take().run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static final class QueuedTask implements Comparable<QueuedTask> {
        private final int priority;
        private final long order;
        private final Runnable task;

        private QueuedTask(int priority, long order, Runnable task) {
            this.priority = priority;
            this.order = order;
            this.task = task;
        }

        @Override
        public int compareTo(QueuedTask other) {
            int priorityComparison = Integer.compare(priority, other.priority);
            return priorityComparison != 0 ? priorityComparison : Long.compare(order, other.order);
        }

        private void run() {
            task.run();
        }
    }
}