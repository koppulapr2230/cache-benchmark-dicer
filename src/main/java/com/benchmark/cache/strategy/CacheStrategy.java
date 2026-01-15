package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;

import java.util.Optional;

/**
 * Interface for different caching strategies to benchmark.
 * 
 * Implements the patterns discussed in Dicer documentation:
 * 1. Stateless - No caching, always hits backend
 * 2. Local Cache - In-memory cache per instance
 * 3. Remote Cache - Network-based cache (Redis-like)
 * 4. Sharded Cache - Dicer-style affinity-based routing
 */
public interface CacheStrategy {
    
    /**
     * Returns the name of this caching strategy.
     */
    String getName();
    
    /**
     * Retrieves an entry, using whatever caching mechanism this strategy implements.
     * 
     * @param key The key to look up
     * @param metrics Metrics collector to record performance data
     * @return The cache entry, or empty if not found
     */
    Optional<CacheEntry> get(String key, BenchmarkMetrics metrics);
    
    /**
     * Stores an entry in the cache.
     * 
     * @param key The key to store
     * @param entry The entry to cache
     * @param metrics Metrics collector
     */
    void put(String key, CacheEntry entry, BenchmarkMetrics metrics);
    
    /**
     * Invalidates a cached entry.
     * 
     * @param key The key to invalidate
     * @param metrics Metrics collector
     */
    void invalidate(String key, BenchmarkMetrics metrics);
    
    /**
     * Returns current cache size (number of entries).
     */
    long size();
    
    /**
     * Clears all cached entries.
     */
    void clear();
    
    /**
     * Returns a description of this strategy's characteristics.
     */
    default String getDescription() {
        return getName();
    }
    
    /**
     * Simulates initialization/warmup of the cache.
     */
    default void warmup() {
        // Default: no warmup needed
    }
    
    /**
     * Cleanup resources.
     */
    default void shutdown() {
        // Default: no cleanup needed
    }
}
