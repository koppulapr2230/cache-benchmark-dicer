package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.DatabaseBackend;

import java.util.Optional;

/**
 * Direct database access strategy - NO caching.
 * 
 * This represents the pure stateless architecture where every request
 * hits the actual database. This demonstrates the full "database tax"
 * that caching strategies aim to mitigate.
 * 
 * From Dicer documentation:
 * "In a typical stateless model, the application does not retain in-memory 
 * state across requests, and must re-read the data from the database on 
 * every request. This architecture is inherently expensive as every request 
 * incurs a database hit, driving up both operational costs and latency."
 */
public class DatabaseStrategy implements CacheStrategy {
    
    private final DatabaseBackend database;
    
    public DatabaseStrategy(DatabaseBackend database) {
        this.database = database;
    }
    
    @Override
    public String getName() {
        return "DATABASE (Direct - No Cache)";
    }
    
    @Override
    public String getDescription() {
        return "Direct PostgreSQL access with no caching. " +
               "Baseline showing the real 'database tax' with actual network latency.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Always fetch from database - no caching
        CacheEntry entry = database.fetch(key);
        
        long elapsed = System.nanoTime() - startTime;
        metrics.recordLatency(elapsed);
        metrics.recordCacheMiss(); // Always a "miss" since we don't cache
        metrics.recordBytesTransferred(entry.getApproximateSize());
        
        // Record overread - we fetched the whole row
        if (entry.getPayload() != null) {
            metrics.recordOverreadBytes(entry.getPayload().length / 2);
        }
        
        return Optional.of(entry);
    }
    
    @Override
    public void put(String key, CacheEntry entry, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        database.store(key, entry);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        database.delete(key);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() {
        return database.size();
    }
    
    @Override
    public void clear() {
        database.clear();
    }
    
    @Override
    public void warmup() {
        // No warmup needed for direct database access
        // But we can run a few queries to warm up connection pool
        System.out.println("Warming up database connections...");
        BenchmarkMetrics dummy = new BenchmarkMetrics("warmup");
        for (int i = 0; i < 100; i++) {
            get("warmup-key-" + i, dummy);
        }
    }
    
    @Override
    public void shutdown() {
        // Database is managed externally
    }
    
    /**
     * Returns database statistics.
     */
    public String getStats() {
        return String.format(
            "Database Stats - Requests: %d, Avg Latency: %.2f µs",
            database.getTotalRequests(),
            database.getAverageLatencyMicros()
        );
    }
}
