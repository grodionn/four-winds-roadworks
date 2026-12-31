package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

public final class PlanningJobsCheck {
    public static void check() {
        // On a single-core machine there is one worker and the caller. Release the first
        // supplier from the second and verify the original link order.
        var first = new CountDownLatch(1);
        var second = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var order = PlanningJobs.<String>all(List.of(() -> {
            calls.incrementAndGet();
            first.countDown();
            await(second);
            return "first";
        }, () -> {
            calls.incrementAndGet();
            await(first);
            second.countDown();
            return "second";
        }));
        assert order.equals(List.of("first", "second")) && calls.get() == 2;
        assert PlanningJobs.all(List.of()).isEmpty();

        // With every worker busy the caller can finish the tile on its own. When
        // those workers finally catch up, none of the links may run a second time.
        var queue = new ArrayList<Runnable>();
        var work = new ArrayList<Supplier<Integer>>();
        var runs = new AtomicInteger();
        for (int i = 0; i < 257; i++) {
            int id = i;
            work.add(() -> {
                runs.incrementAndGet();
                return id;
            });
        }
        assert PlanningJobs.all(work.subList(0, 1), queue::add).equals(List.of(0)) && queue.isEmpty();
        var result = PlanningJobs.all(work, queue::add);
        assert !queue.isEmpty() && queue.size() <= 4 : queue.size();
        assert result.size() == work.size();
        for (int i = 0; i < result.size(); i++)
            assert result.get(i) == i;
        queue.forEach(Runnable::run);
        assert runs.get() == 258;

        // Two links claim the same column. They must see precisely one completed value.
        Cache<Long, Object> cache = CacheBuilder.newBuilder().maximumSize(1).build();
        var readers = new CountDownLatch(2);
        var loads = new AtomicInteger();
        long key = Column.key(-1, 0);
        Supplier<Object> read = () -> {
            readers.countDown();
            await(readers);
            return Caches.once(cache, key, () -> {
                loads.incrementAndGet();
                return new Object();
            });
        };
        var values = PlanningJobs.all(List.of(read, read));
        assert loads.get() == 1 && values.get(0) == values.get(1);
        Caches.once(cache, Column.key(0, -1), Object::new);
        Object again = read.get();
        assert again != values.get(0) && loads.get() == 2 : "stale entry after eviction";

        // Failures must reach the caller unchanged and leave a retryable cache key.
        var failure = new IllegalStateException("planned failure");
        long missing = Column.key(0, 0);
        try {
            PlanningJobs.all(List.of(() -> 42, () -> Caches.once(cache, missing, () -> { throw failure; })));
            throw new AssertionError("planner swallowed failure");
        } catch (IllegalStateException e) {
            assert e == failure;
        }
        assert cache.getIfPresent(missing) == null;
        var retry = PlanningJobs.all(List.of(() -> Caches.once(cache, missing, () -> "ready")));
        assert retry.equals(List.of("ready"));
        checkFailedLoad();
    }

    private static void checkFailedLoad() {
        Cache<String, Object> cache = CacheBuilder.newBuilder().build();
        var io = new java.io.IOException("survey interrupted");
        try {
            Caches.once(cache, "column", () -> { throw io; });
            throw new AssertionError("cache swallowed a checked failure");
        } catch (IllegalStateException wrapped) {
            assert wrapped.getCause() == io : "lost the original I/O failure";
        }

        var error = new AssertionError("invalid height");
        try {
            Caches.once(cache, "column", () -> { throw error; });
            throw new AssertionError("cache swallowed a failed height check");
        } catch (AssertionError caught) {
            assert caught == error : "cache replaced the original error";
        }
        assert cache.getIfPresent("column") == null : "failed survey was cached";
        assert Caches.once(cache, "column", () -> 64).equals(64) : "retry after failure";
    }

    private static void await(CountDownLatch latch) {
        try {
            // Only a deadlock guard. Neither scheduling order nor elapsed time decides the result.
            if (!latch.await(30, TimeUnit.SECONDS)) throw new AssertionError("planner did not make progress");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
