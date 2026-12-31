package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.util.concurrent.ExecutionError;
import com.google.common.util.concurrent.UncheckedExecutionException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;

public final class Caches {
    private Caches() {}

    /**
     * Let callers catch the original runtime exception or error from a failed cache load. Wrap checked
     * exceptions in IllegalStateException.
     */
    public static <K, V> V once(Cache<K, V> cache, K key, Callable<V> make) {
        try {
            return cache.get(key, make);
        } catch (ExecutionException | UncheckedExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            if (e.getCause() instanceof Error r) throw r;
            throw new IllegalStateException(e.getCause());
        } catch (ExecutionError e) {
            throw (Error) e.getCause();
        }
    }
}
