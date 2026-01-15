package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.shard.ShardAssignment;
import com.benchmark.cache.simulator.BackendSimulator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Sharded local cache strategy - simulates Dicer's approach.
 * 
 * This is the key insight from Dicer: by colocating state with computation
 * and using consistent sharding, we get:
 * 
 * 1. Sub-microsecond local cache access (no network hop)
 * 2. No serialization overhead
 * 3. No overread problem (direct object access)
 * 4. High cache hit rates (keys routed to same pod)
 * 5. Efficient memory usage (no duplication across pods)
 * 
 * From Dicer documentation:
 * "By colocating in-memory state with the computation that operates on it, 
 * Dicer enables applications to achieve low latency, high availability, 
 * and cost efficiency at scale."
 * 
 * The key difference from simple local caching is the COORDINATION:
 * - Keys are consistently routed to the same pod
 * - Each pod only caches its assigned keys
 * - No cache inconsistency between pods
 */
public class ShardedCacheStrategy implements CacheStrategy {
    
    private final BackendSimulator backend;
    private final ShardAssignment assignment;
    private final String currentPodId;
    
    // Each pod has its own local cache for assigned keys
    private final Map<String, Cache<String, CacheEntry>> podCaches;
    private final long cacheSize;
    private final long ttlSeconds;
    
    /**
     * Creates a sharded cache strategy simulating multiple pods.
     * 
     * @param backend The backend database simulator
     * @param numPods Number of pods in the cluster
     * @param currentPodId The pod this instance represents
     * @param cacheSize Max entries per pod cache
     * @param ttlSeconds Cache TTL
     */
    public ShardedCacheStrategy(BackendSimulator backend, int numPods, 
                                 String currentPodId, long cacheSize, long ttlSeconds) {
        this.backend = backend;
        this.assignment = new ShardAssignment(numPods);
        this.currentPodId = currentPodId;
        this.cacheSize = cacheSize;
        this.ttlSeconds = ttlSeconds;
        this.podCaches = new ConcurrentHashMap<>();
        
        // Initialize cache for each pod
        for (String podId : assignment.getAllPods()) {
            podCaches.put(podId, createCache());
        }
    }
    
    /**
     * Simplified constructor for single-pod simulation.
     */
    public ShardedCacheStrategy(BackendSimulator backend, int numPods) {
        this(backend, numPods, "pod-0", 100_000, 300);
    }
    
    private Cache<String, CacheEntry> createCache() {
        return Caffeine.newBuilder()
            .maximumSize(cacheSize)
            .expireAfterWrite(ttlSeconds, TimeUnit.SECONDS)
            .recordStats()
            .build();
    }
    
    @Override
    public String getName() {
        return "SHARDED CACHE (Dicer-style)";
    }
    
    @Override
    public String getDescription() {
        return "Dicer-style sharded local caching. Keys are consistently routed " +
               "to the same pod, which maintains a local cache. Eliminates network " +
               "latency, serialization overhead, and the overread problem.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Route key to appropriate pod (this is what Clerk does)
        String targetPod = assignment.routeKey(key);
        Cache<String, CacheEntry> cache = podCaches.get(targetPod);
        
        // Record load for potential hot key detection
        assignment.recordLoad(key);
        
        // Try local cache
        CacheEntry cached = cache.getIfPresent(key);
        
        if (cached != null) {
            // Cache hit! This is the fast path that Dicer enables
            // - No network hop
            // - No serialization
            // - Direct object access (no overread)
            long elapsed = System.nanoTime() - startTime;
            metrics.recordLatency(elapsed);
            metrics.recordCacheHit();
            // No bytes transferred - local access!
            // No overread - we access the object directly
            return Optional.of(cached);
        }
        
        // Cache miss - fetch from backend
        // This only happens on cold start or after eviction
        CacheEntry entry = backend.fetch(key);
        
        // Store in the local cache for this pod's shard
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
        
        // Route to appropriate pod
        String targetPod = assignment.routeKey(key);
        Cache<String, CacheEntry> cache = podCaches.get(targetPod);
        
        // Update local cache
        cache.put(key, entry);
        
        // Write-through to backend
        backend.store(key, entry);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Route to appropriate pod
        String targetPod = assignment.routeKey(key);
        Cache<String, CacheEntry> cache = podCaches.get(targetPod);
        
        cache.invalidate(key);
        backend.delete(key);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() {
        return podCaches.values().stream()
            .mapToLong(Cache::estimatedSize)
            .sum();
    }
    
    @Override
    public void clear() {
        podCaches.values().forEach(Cache::invalidateAll);
    }
    
    @Override
    public void warmup() {
        // Warm up each pod's cache with its assigned keys
        int keysPerPod = (int) Math.min(1000, cacheSize);
        for (int i = 0; i < keysPerPod * podCaches.size(); i++) {
            String key = "warmup-key-" + i;
            String targetPod = assignment.routeKey(key);
            Cache<String, CacheEntry> cache = podCaches.get(targetPod);
            CacheEntry entry = backend.fetch(key);
            cache.put(key, entry);
        }
    }
    
    /**
     * Returns the current shard assignment.
     */
    public ShardAssignment getAssignment() {
        return assignment;
    }
    
    /**
     * Returns cache statistics for a specific pod.
     */
    public String getPodStats(String podId) {
        Cache<String, CacheEntry> cache = podCaches.get(podId);
        if (cache == null) return "Pod not found";
        
        var stats = cache.stats();
        return String.format(
            "Pod %s - Entries: %d, Hits: %d, Misses: %d, HitRate: %.2f%%",
            podId,
            cache.estimatedSize(),
            stats.hitCount(),
            stats.missCount(),
            stats.hitRate() * 100
        );
    }
    
    /**
     * Returns overall statistics across all pods.
     */
    public String getOverallStats() {
        StringBuilder sb = new StringBuilder();
        sb.append("Sharded Cache Statistics:\n");
        
        long totalEntries = 0;
        long totalHits = 0;
        long totalMisses = 0;
        
        for (Map.Entry<String, Cache<String, CacheEntry>> entry : podCaches.entrySet()) {
            var stats = entry.getValue().stats();
            totalEntries += entry.getValue().estimatedSize();
            totalHits += stats.hitCount();
            totalMisses += stats.missCount();
            sb.append("  ").append(getPodStats(entry.getKey())).append("\n");
        }
        
        double overallHitRate = (totalHits + totalMisses) > 0 
            ? (double) totalHits / (totalHits + totalMisses) * 100 
            : 0;
        
        sb.append(String.format("  Overall: %d entries, %.2f%% hit rate\n", 
            totalEntries, overallHitRate));
        
        return sb.toString();
    }
}
