package com.benchmark.cache;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.shard.ShardAssignment;
import com.benchmark.cache.shard.SliceKey;
import com.benchmark.cache.simulator.BackendSimulator;
import com.benchmark.cache.simulator.NetworkSimulator;
import com.benchmark.cache.strategy.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for cache benchmark components.
 */
class CacheBenchmarkTest {
    
    private BackendSimulator backend;
    private NetworkSimulator network;
    private BenchmarkMetrics metrics;
    
    @BeforeEach
    void setUp() {
        // Use minimal latency for fast tests
        backend = new BackendSimulator(10, 5, 256);
        network = new NetworkSimulator(10, 5);
        metrics = new BenchmarkMetrics("test");
    }
    
    @Test
    @DisplayName("CacheEntry creation and serialization")
    void testCacheEntry() {
        CacheEntry entry = CacheEntry.createSample("test-1", 1024);
        
        assertNotNull(entry);
        assertEquals("test-1", entry.getId());
        assertEquals(1024, entry.getPayload().length);
        assertTrue(entry.getApproximateSize() > 1024);
    }
    
    @Test
    @DisplayName("SliceKey hashing consistency")
    void testSliceKeyHashing() {
        SliceKey key1 = SliceKey.fromKey("user-123");
        SliceKey key2 = SliceKey.fromKey("user-123");
        SliceKey key3 = SliceKey.fromKey("user-456");
        
        assertEquals(key1, key2, "Same key should produce same hash");
        assertNotEquals(key1, key3, "Different keys should produce different hashes");
    }
    
    @Test
    @DisplayName("ShardAssignment routing consistency")
    void testShardAssignmentRouting() {
        ShardAssignment assignment = new ShardAssignment(4);
        
        // Same key should always route to same pod
        String pod1 = assignment.routeKey("test-key");
        String pod2 = assignment.routeKey("test-key");
        
        assertEquals(pod1, pod2, "Same key should always route to same pod");
        assertNotNull(pod1);
        assertTrue(pod1.startsWith("pod-"));
    }
    
    @Test
    @DisplayName("StatelessStrategy always misses cache")
    void testStatelessStrategy() {
        backend.populate(100);
        CacheStrategy strategy = new StatelessStrategy(backend);
        
        var result1 = strategy.get("key-1", metrics);
        var result2 = strategy.get("key-1", metrics);
        
        assertTrue(result1.isPresent());
        assertTrue(result2.isPresent());
        assertEquals(0, metrics.getCacheHitRate(), "Stateless should have 0% hit rate");
    }
    
    @Test
    @DisplayName("LocalCacheStrategy caches entries")
    void testLocalCacheStrategy() {
        backend.populate(100);
        CacheStrategy strategy = new LocalCacheStrategy(backend, 1000, 300);
        BenchmarkMetrics localMetrics = new BenchmarkMetrics("local");
        
        // First access - cache miss
        var result1 = strategy.get("key-1", localMetrics);
        assertTrue(result1.isPresent());
        
        // Second access - should be cache hit
        var result2 = strategy.get("key-1", localMetrics);
        assertTrue(result2.isPresent());
        
        assertTrue(localMetrics.getCacheHitRate() > 0, "Should have some cache hits");
    }
    
    @Test
    @DisplayName("ShardedCacheStrategy routes correctly")
    void testShardedCacheStrategy() {
        backend.populate(100);
        ShardedCacheStrategy strategy = new ShardedCacheStrategy(backend, 4);
        BenchmarkMetrics shardedMetrics = new BenchmarkMetrics("sharded");
        
        // Access same key multiple times
        for (int i = 0; i < 10; i++) {
            var result = strategy.get("key-1", shardedMetrics);
            assertTrue(result.isPresent());
        }
        
        // Should have high hit rate after first access
        assertTrue(shardedMetrics.getCacheHitRate() > 0.8, 
            "Sharded cache should have >80% hit rate: " + shardedMetrics.getCacheHitRate());
    }
    
    @Test
    @DisplayName("NetworkSimulator adds latency")
    void testNetworkSimulator() {
        CacheEntry entry = CacheEntry.createSample("test", 256);
        
        long start = System.nanoTime();
        var result = network.simulateRoundTrip(entry);
        long elapsed = System.nanoTime() - start;
        
        assertNotNull(result.entry);
        assertTrue(result.bytes > 0);
        assertTrue(elapsed > network.getBaseLatencyNanos() / 2, 
            "Should have noticeable latency");
    }
    
    @Test
    @DisplayName("BenchmarkMetrics tracks statistics correctly")
    void testBenchmarkMetrics() {
        BenchmarkMetrics m = new BenchmarkMetrics("test");
        m.start();
        
        for (int i = 0; i < 100; i++) {
            m.recordLatency(1000); // 1µs
            if (i % 2 == 0) {
                m.recordCacheHit();
            } else {
                m.recordCacheMiss();
            }
        }
        
        m.stop();
        
        assertEquals(100, m.getTotalOperations());
        assertEquals(0.5, m.getCacheHitRate(), 0.01);
        assertTrue(m.getThroughputOpsPerSec() > 0);
    }
}
