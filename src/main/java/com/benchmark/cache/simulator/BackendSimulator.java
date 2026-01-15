package com.benchmark.cache.simulator;

import com.benchmark.cache.model.CacheEntry;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Simulates a backend database/storage system.
 * 
 * This represents what stateless services hit on every request -
 * the "database tax" that Dicer helps eliminate through sharding
 * and local caching.
 */
public class BackendSimulator {
    
    // Simulated database storage
    private final ConcurrentHashMap<String, CacheEntry> storage = new ConcurrentHashMap<>();
    
    // Configurable parameters
    private final long baseLatencyNanos;      // Base database latency
    private final long latencyJitterNanos;    // Random jitter
    private final int payloadSizeBytes;       // Size of cached entries
    
    // Statistics
    private long totalRequests = 0;
    private long totalLatencyNanos = 0;
    
    /**
     * Creates a backend simulator with realistic latency characteristics.
     * 
     * @param baseLatencyMicros Base latency in microseconds (e.g., 500-2000 for DB)
     * @param latencyJitterMicros Random jitter in microseconds
     * @param payloadSizeBytes Size of payload data
     */
    public BackendSimulator(long baseLatencyMicros, long latencyJitterMicros, int payloadSizeBytes) {
        this.baseLatencyNanos = baseLatencyMicros * 1000;
        this.latencyJitterNanos = latencyJitterMicros * 1000;
        this.payloadSizeBytes = payloadSizeBytes;
    }
    
    /**
     * Default constructor with typical database latency (1ms base, 500µs jitter).
     */
    public BackendSimulator() {
        this(1000, 500, 1024); // 1ms base, 0.5ms jitter, 1KB payload
    }
    
    /**
     * Fetches data from the "database", simulating latency.
     * This is what happens on every cache miss or stateless request.
     */
    public CacheEntry fetch(String key) {
        long startTime = System.nanoTime();
        
        // Simulate database latency
        simulateLatency();
        
        // Get or create entry
        CacheEntry entry = storage.computeIfAbsent(key, 
            k -> CacheEntry.createSample(k, payloadSizeBytes));
        
        long elapsed = System.nanoTime() - startTime;
        totalRequests++;
        totalLatencyNanos += elapsed;
        
        return entry;
    }
    
    /**
     * Writes data to the "database".
     */
    public void store(String key, CacheEntry entry) {
        simulateLatency();
        storage.put(key, entry);
    }
    
    /**
     * Deletes data from the "database".
     */
    public void delete(String key) {
        simulateLatency();
        storage.remove(key);
    }
    
    /**
     * Pre-populates the backend with test data.
     */
    public void populate(int numEntries) {
        for (int i = 0; i < numEntries; i++) {
            String key = "key-" + i;
            storage.put(key, CacheEntry.createSample(key, payloadSizeBytes));
        }
    }
    
    /**
     * Simulates database latency with jitter.
     */
    private void simulateLatency() {
        long jitter = latencyJitterNanos > 0 
            ? ThreadLocalRandom.current().nextLong(latencyJitterNanos) 
            : 0;
        long totalDelay = baseLatencyNanos + jitter;
        
        // Busy-wait for more accurate timing (vs Thread.sleep)
        long deadline = System.nanoTime() + totalDelay;
        while (System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }
    
    /**
     * Returns the simulated network latency for accessing this backend.
     */
    public long getSimulatedLatencyNanos() {
        return baseLatencyNanos + (latencyJitterNanos / 2);
    }
    
    public int getPayloadSizeBytes() {
        return payloadSizeBytes;
    }
    
    public long getTotalRequests() {
        return totalRequests;
    }
    
    public double getAverageLatencyMicros() {
        return totalRequests > 0 ? (totalLatencyNanos / totalRequests) / 1000.0 : 0;
    }
    
    public void resetStats() {
        totalRequests = 0;
        totalLatencyNanos = 0;
    }
    
    public int size() {
        return storage.size();
    }
    
    public void clear() {
        storage.clear();
        resetStats();
    }
}
