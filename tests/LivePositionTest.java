package org.circularcollider;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercise observation ageing and cancellation without credentials or external services. */
public final class LivePositionTest {
    private static int assertions;
    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) { throw new AssertionError(message); }
    }
    private static final class Source implements LivePositionController.Source {
        boolean cancelled;
        boolean fail;
        public List<LiveVehicle> fetch(String route) throws LivePositionController.Failure {
            if (fail) { throw new LivePositionController.Failure("Authentication rejected.", false); }
            return Collections.emptyList();
        }
        public void cancel() { cancelled = true; }
    }
    public static void main(String[] arguments) throws Exception {
        Instant now = Instant.parse("2026-11-27T18:00:00Z");
        LiveVehicle fresh = new LiveVehicle("12345", "Campus", -23.56, -46.72, now);
        check(fresh.is_visible(now) && !fresh.is_stale(now), "Fresh observations must be visible.");
        check(fresh.is_stale(now.plusSeconds(90)), "Stale boundary must be explicit.");
        check(fresh.is_visible(now.plusSeconds(299)), "Stale observations remain visible briefly.");
        check(!fresh.is_visible(now.plusSeconds(300)), "Expired observations must disappear.");
        check(!fresh.is_visible(now.minusSeconds(61)), "Future timestamps must not look fresh.");
        try { new LiveVehicle("12345", "Campus", Double.NaN, -46.72, now); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { assertions++; }
        check(LivePositionController.retry_seconds(1) == 20, "Initial retry interval.");
        check(LivePositionController.retry_seconds(8) == 160, "Backoff must remain bounded.");

        ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
        worker.setRemoveOnCancelPolicy(true);
        BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        AtomicInteger delivered = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        LivePositionController controller = new LivePositionController(worker, callbacks::add, new LivePositionController.Listener() {
            public void positions(List<LiveVehicle> vehicles) { delivered.incrementAndGet(); }
            public void failure(String message, boolean retrying) {
                check(!retrying, "Rejected tokens must not be polled repeatedly.");
                failures.incrementAndGet();
            }
        });
        try {
            check(worker.getTaskCount() == 0, "Constructing the controller must not connect.");
            Source first = new Source();
            controller.start(first, "8085-10");
            Runnable old_result = callbacks.poll(2, TimeUnit.SECONDS);
            check(old_result != null, "First request must complete.");
            controller.stop();
            old_result.run();
            check(delivered.get() == 0 && first.cancelled, "Switching off must cancel and discard pending results.");
            Source second = new Source();
            controller.start(second, "8085-10");
            Runnable old_route = callbacks.poll(2, TimeUnit.SECONDS);
            check(old_route != null, "Second request must complete.");
            Source third = new Source();
            controller.start(third, "8082-10");
            old_route.run();
            check(delivered.get() == 0 && second.cancelled, "Route changes must discard previous-route data.");
            Runnable current = callbacks.poll(2, TimeUnit.SECONDS);
            check(current != null, "Current route request must complete.");
            current.run();
            check(delivered.get() == 1, "Current data must be delivered.");
            Source rejected = new Source();
            rejected.fail = true;
            controller.start(rejected, "8082-10");
            Runnable failure = callbacks.poll(2, TimeUnit.SECONDS);
            check(failure != null, "Authentication failure must be reported.");
            failure.run();
            check(failures.get() == 1, "Failure must reach the interface once.");
            worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
            check(worker.getQueue().isEmpty(), "Authentication rejection must stop automatic retries.");
        } finally { controller.close(); }
        System.out.println("PASS: " + assertions + " live-position assertions.");
    }
}
