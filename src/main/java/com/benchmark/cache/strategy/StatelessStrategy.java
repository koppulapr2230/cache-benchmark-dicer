package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.BackendSimulator;

import java.util.Optional;

/**
 * Stateless caching strategy - NO caching at all.
 * 
 * This represents the baseline stateless architecture where every request
 * hits the backend database. This is what many services start with for
 * simplicity, but it has significant drawbacks:
 * 
 * 1. Every request incurs database latency
 * 2. Database becomes a bottleneck under load
 * 3. Higher operational costs
 * 
 * As noted in Dicer's documentation: "This is inherently expensive as 
 * every request incurs a database hit, driving up both operational 
 * costs and latency."
 */
public class StatelessStrategy implements CacheStrategy {
    
    private final BackendSimulator backend;
    
    public StatelessStrategy(BackendSimulator backend) {
        this.backend = backend;
    }
    
    @Override
    public String getName() {
        return "STATELESS (No Cache)";
    }
    
    @Override
    public String getDescription() {
        return "No caching - every request hits the database. " +
               "Baseline for comparison showing the 'database tax' problem.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Always fetch from backend - no caching
        CacheEntry entry = backend.fetch(key);
        
        // Record metrics
        long elapsed = System.nanoTime() - startTime;
        metrics.recordLatency(elapsed);
        metrics.recordCacheMiss(); // Always a "miss" since we don't cache
        metrics.recordBytesTransferred(entry.getApproximateSize());
        
        // The entire payload is transferred but often only part is used
        // This simulates the "overread" problem
        metrics.recordOverreadBytes(entry.getPayload().length / 2); // Assume 50% overread
        
        return Optional.of(entry);
    }
    
    @Override
    public void put(String key, CacheEntry entry, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Write directly to backend
        backend.store(key, entry);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        backend.delete(key);
        
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() {
        return 0; // No cache
    }
    
    @Override
    public void clear() {
        // Nothing to clear
    }
}
