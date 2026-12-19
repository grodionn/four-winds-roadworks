package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Plans a tile's links side by side. Planned one after another, they would hold up every chunk waiting for that tile,
 * while the other generation threads often stand idle. Each link comes out the same whichever thread plans it.
 */
final class PlanningJobs {
    private static final int WORKERS=Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2));
    private static final ExecutorService PLANNERS=Executors.newFixedThreadPool(
            WORKERS,new ThreadFactory() {
                private final AtomicInteger count=new AtomicInteger();
                @Override public Thread newThread(Runnable task) {
                    var thread=new Thread(task,"Four Winds road planner "+count.incrementAndGet());
                    thread.setDaemon(true);
                    thread.setPriority(Thread.MIN_PRIORITY);
                    return thread;
                }
            });

    private PlanningJobs() {}

    /** Does all the work, in any order, and returns the results in the order the work was given. */
    static <T> List<T> all(List<Supplier<T>> work) {
        return all(work,PLANNERS);
    }

    static <T> List<T> all(List<Supplier<T>> work,Executor planners) {
        if (work.isEmpty()) return new ArrayList<>();
        var jobs=new ArrayList<Job<T>>(work.size());
        for (var item:work) jobs.add(new Job<>(item));
        if (jobs.size()==1) jobs.get(0).run();
        else {
            // Queue at most one helper per worker. The caller can claim every
            // remaining link itself if the pool is busy with another tile.
            var next=new AtomicInteger();
            Runnable drain=()->{
                for (int i=next.getAndIncrement();i<jobs.size();i=next.getAndIncrement()) jobs.get(i).run();
            };
            int helpers=Math.min(WORKERS,jobs.size()-1);
            for (int i=0;i<helpers;i++) planners.execute(drain);
            drain.run();
        }
        var results=new ArrayList<T>(jobs.size());
        for (var job:jobs) results.add(job.join());
        return results;
    }

    /** One piece of work, done by whichever thread claims it first. */
    private static final class Job<T> {
        private final Supplier<T> work;
        private final CompletableFuture<T> result=new CompletableFuture<>();

        Job(Supplier<T> work) { this.work=work; }

        void run() {
            try { result.complete(work.get()); }
            catch (Throwable e) { result.completeExceptionally(e); }
        }

        T join() {
            try { return result.join(); }
            catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException r) throw r;
                if (e.getCause() instanceof Error r) throw r;
                throw e;
            }
        }
    }
}
