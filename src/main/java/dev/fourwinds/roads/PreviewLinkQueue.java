package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * One queue per preview plan. A tile worker registers its links and helps run the nearest unclaimed
 * ones. It never waits for another worker: the worker finishing a link calls all its subscribers.
 * Only queue bookkeeping takes the monitor. Planning and delivery (including forks) run outside.
 */
final class PreviewLinkQueue<K,V> {
    private long sequence;
    private Set<Long> preferred=Set.of();
    private record Request<V>(long tile,BooleanSupplier active,Consumer<V> deliver) {}
    private final class Task implements Comparable<Task> {
        final K key;
        final long distance,order=sequence++;
        final Supplier<V> plan;
        final ArrayList<Request<V>> requests=new ArrayList<>();
        boolean urgent;

        Task(K key,long distance,Supplier<V> plan) { this.key=key; this.distance=distance; this.plan=plan; }

        @Override public int compareTo(Task other) {
            if (urgent!=other.urgent) return urgent?-1:1;
            int byDistance=Long.compare(distance,other.distance);
            return byDistance!=0?byDistance:Long.compare(order,other.order);
        }
    }

    private final PriorityQueue<Task> todo=new PriorityQueue<>();
    private final HashMap<K,Task> pending=new HashMap<>();
    private final LinkedHashMap<K,V> done=new LinkedHashMap<>(64,0.75f,true);
    private final int capacity;

    PreviewLinkQueue(int capacity) { this.capacity=capacity; }

    synchronized int queued() { return todo.size(); }

    // A clicked tile can be waiting for a link submitted by an entirely different tile.
    // Only the unclaimed heap is reordered. Running searches keep all their subscribers.
    synchronized void prefer(Set<Long> tiles) {
        if (preferred.equals(tiles)) return;
        preferred=Set.copyOf(tiles);
        if (todo.isEmpty()) return;
        var order=new ArrayList<>(todo);
        todo.clear();
        for (var task:order) {
            task.urgent=false;
            for (var request:task.requests)
                if (preferred.contains(request.tile)) { task.urgent=true; break; }
            todo.add(task);
        }
    }

    // A cancelled request receives null so that its tile can retire without caching partial results.
    void submit(K key,long distance,Supplier<V> plan,BooleanSupplier requested,Consumer<V> deliver) {
        submit(0,key,distance,plan,requested,deliver);
    }

    void submit(long tile,K key,long distance,Supplier<V> plan,BooleanSupplier requested,Consumer<V> deliver) {
        V result;
        synchronized (this) {
            result=done.get(key);
            if (result==null) {
                var task=pending.get(key);
                if (task==null) {
                    task=new Task(key,distance,plan);
                    task.urgent=!preferred.isEmpty() && preferred.contains(tile);
                    pending.put(key,task);
                    todo.add(task);
                } else if (!task.urgent && !preferred.isEmpty() && preferred.contains(tile) && todo.remove(task)) {
                    task.urgent=true;
                    todo.add(task);
                }
                task.requests.add(new Request<>(tile,requested,deliver));
                return;
            }
        }
        deliver.accept(requested.getAsBoolean()?result:null);
    }

    void drain() { help(Integer.MAX_VALUE,()->true); }

    // A worker's time slice is independent of the capacity of the shared result cache.
    int help(int quota,BooleanSupplier available) {
        int claimed=0;
        while (claimed<quota && available.getAsBoolean()) {
            Task task;
            boolean live=false;
            synchronized (this) {
                task=todo.poll();
                if (task==null) break;
                for (var request:task.requests)
                    if (request.active.getAsBoolean()) { live=true; break; }
                if (!live) pending.remove(task.key);
            }
            V result=null;
            if (live) {
                result=task.plan.get();
                synchronized (this) {
                    pending.remove(task.key);
                    done.put(task.key,result);
                    if (done.size()>capacity) done.remove(done.keySet().iterator().next());
                }
            }
            // No further subscriptions can join this task after its removal from pending.
            for (var request:task.requests)
                request.deliver.accept(request.active.getAsBoolean()?result:null);
            claimed++;
        }
        return claimed;
    }
}
