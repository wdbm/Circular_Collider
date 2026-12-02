package org.circularcollider;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Poll one selected route and discard results from stopped or superseded sessions. */
public final class LivePositionController {
    public interface Source {
        List<LiveVehicle> fetch(String route_id) throws Failure;
        void cancel();
    }
    public interface Listener {
        void positions(List<LiveVehicle> vehicles);
        void failure(String message, boolean retrying);
    }
    public static final class Failure extends Exception {
        public final boolean retryable;
        public Failure(String message, boolean retryable) { super(message); this.retryable = retryable; }
    }
    public static final int POLL_SECONDS = 20;
    private final ScheduledExecutorService worker;
    private final Executor delivery;
    private final Listener listener;
    private ScheduledFuture<?> pending;
    private Source source;
    private long generation;

    public LivePositionController(ScheduledExecutorService worker, Executor delivery, Listener listener) {
        this.worker = worker;
        this.delivery = delivery;
        this.listener = listener;
    }

    public synchronized void start(Source next_source, String route_id) {
        stop();
        source = next_source;
        schedule(next_source, route_id, generation, 0, 0);
    }

    public synchronized void stop() {
        generation++;
        if (pending != null) { pending.cancel(true); pending = null; }
        if (source != null) { source.cancel(); source = null; }
    }

    public synchronized void close() { stop(); worker.shutdownNow(); }

    public static int retry_seconds(int failures) {
        return POLL_SECONDS * (1 << Math.min(3, Math.max(0, failures - 1)));
    }

    private synchronized void schedule(Source current, String route_id, long request_generation, int failures, int delay) {
        if (generation != request_generation || source != current) { return; }
        pending = worker.schedule(() -> {
            try {
                List<LiveVehicle> vehicles = current.fetch(route_id);
                deliver(request_generation, () -> listener.positions(vehicles));
                schedule(current, route_id, request_generation, 0, POLL_SECONDS);
            } catch (Failure error) {
                deliver(request_generation, () -> listener.failure(error.getMessage(), error.retryable));
                if (error.retryable) {
                    schedule(current, route_id, request_generation, failures + 1, retry_seconds(failures + 1));
                }
            }
        }, delay, TimeUnit.SECONDS);
    }

    private void deliver(long request_generation, Runnable action) {
        delivery.execute(() -> {
            synchronized (LivePositionController.this) {
                if (generation == request_generation && source != null) { action.run(); }
            }
        });
    }
}
