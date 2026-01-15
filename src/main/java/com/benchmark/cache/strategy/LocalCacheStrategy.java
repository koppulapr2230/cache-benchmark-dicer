package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.BackendSimulator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Local in-memory cache strategy using Caffeine.
 * 
 * This represents a simple improvement over stateless: cache data locally
 * in each service instance's memory. Benefits:
 * 
 * 1. Sub-microsecond access for cached data (no network hop)
 * 2. No serialization overhead
 * 3. Direct object access (no overread problem)
 * 
 * However, without coordination (like Dicer provides), local caches have issues:
 * 
 * 1. Cache inconsistency between instances
 * 2. Inefficient memory usage (same data cached on multiple instances)
 * 3. Cold start problem on restarts
 * 4. No coordination for cache invalidation
 * 
 * Dicer solves these by ensuring each key is owned by a specific pod,
 * so the local cache is authoritative for its assigned keys.
 */
public class LocalCacheStrategy implements CacheStrategy {
    
    private final BackendSimulator backend;
    private final Cache<String, CacheEntry> cache;
    private final long maxSize;
    
    public LocalCacheStrategy(BackendSimulator backend, long maxSize, long ttlSeconds) {
        this.backend = backend;
        this.maxSize = maxSize;
        this.cache = Caffeine.newBuilder()
            .maximumSize(maxSize)
            .expireAfterWrite(ttlSeconds, TimeUnit.SECONDS)
            .recordStats()
            .build();
    }
    
    /**
     * Default constructor with reasonable defaults.
     */
    public LocalCacheStrategy(BackendSimulator backend) {
        this(backend, 100_000, 300); // 100K entries, 5 minute TTL
    }
    
    @Override
    public String getName() {
        return "LOCAL CACHE (In-Memory)";
    }
    
    @Override
    public String getDescription() {
        return "Local in-memory cache using Caffeine. Fast access for cached data, " +
               "but no coordination between instances. Shows benefits of local caching " +
               "without sharding coordination.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Try local cache first
        CacheEntry cached = cache.getIfPresent(key);
        
        if (cached != null) {
            // Cache hit - very fast, no network, no serialization
            long elapsed = System.nanoTime() - startTime;
            metrics.recordLatency(elapsed);
            metrics.recordCacheHit();
            // No bytes transferred (local access)
            // No overread (direct object access - we can access just what we need)
            return Optional.of(cached);
        }
        
        // Cache miss - fetch from backend
        CacheEntry entry = backend.fetch(key);
        
        // Store in cache
        cache.put(key, entry);
        
        long elapsed = System.nanoTime() - startTime;
        metrics.recordLatency(elapsed);
        metrics.recordCacheMiss();
        metrics.recordBytesTransferred(entry.getApproximateSize());
        
        return Optional.of(entry);
    }
    
    @Override
    public void put(String key, CacheEntry entry, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Update local cache
        cache.put(key, entry);
        
        // Also write to backend (write-through)
        backend.store(key, entry);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        cache.invalidate(key);
        backend.delete(key);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() {
        return cache.estimatedSize();
    }
    
    @Override
    public void clear() {
        cache.invalidateAll();
    }
    
    /**
     * Returns Caffeine cache statistics.
     */
    public String getStats() {
        var stats = cache.stats();
        return String.format(
            "LocalCache Stats - Hits: %d, Misses: %d, HitRate: %.2f%%, Evictions: %d",
            stats.hitCount(),
            stats.missCount(),
            stats.hitRate() * 100,
            stats.evictionCount()
        );
    }
    
    @Override
    public void warmup() {
        // Pre-warm the cache with some entries
        for (int i = 0; i < Math.min(1000, maxSize); i++) {
            String key = "warmup-key-" + i;
            CacheEntry entry = backend.fetch(key);
            cache.put(key, entry);
        }
    }
}
