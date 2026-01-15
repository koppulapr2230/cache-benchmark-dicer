package com.benchmark.cache.benchmark;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.BackendSimulator;
import com.benchmark.cache.simulator.NetworkSimulator;
import com.benchmark.cache.strategy.*;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * JMH Benchmarks for comparing cache strategies.
 * 
 * This benchmark suite demonstrates the performance characteristics that
 * Dicer's documentation describes:
 * 
 * 1. Stateless: "every request incurs a database hit"
 * 2. Remote Cache: "network latency tax" + "serialization overhead"
 * 3. Local Cache: Fast but no coordination
 * 4. Sharded Cache (Dicer-style): Best of all worlds
 * 
 * Run with: java -jar target/cache-benchmark.jar
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Benchmark)
@Warmup(iterations = 3, time = 2, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 5, timeUnit = TimeUnit.SECONDS)
@Fork(value = 1, jvmArgs = {"-Xms2G", "-Xmx2G"})
public class CacheBenchmark {
    
    @Param({"1000", "10000"})
    private int keySpaceSize;
    
    @Param({"256", "1024", "4096"})
    private int payloadSizeBytes;
    
    @Param({"0.8", "0.95"})
    private double hitRateTarget;  // Controls key distribution
    
    private BackendSimulator backend;
    private NetworkSimulator network;
    
    private CacheStrategy statelessStrategy;
    private CacheStrategy localCacheStrategy;
    private CacheStrategy remoteCacheStrategy;
    private CacheStrategy shardedCacheStrategy;
    
    private BenchmarkMetrics statelessMetrics;
    private BenchmarkMetrics localMetrics;
    private BenchmarkMetrics remoteMetrics;
    private BenchmarkMetrics shardedMetrics;
    
    // Pre-generated keys for consistent testing
    private String[] testKeys;
    private int keyIndex;
    
    @Setup(Level.Trial)
    public void setup() {
        // Configure simulators
        backend = new BackendSimulator(500, 200, payloadSizeBytes); // 500µs base DB latency
        network = new NetworkSimulator(150, 50); // 150µs network latency
        
        // Pre-populate backend
        backend.populate(keySpaceSize);
        
        // Initialize strategies
        statelessStrategy = new StatelessStrategy(backend);
        localCacheStrategy = new LocalCacheStrategy(backend, keySpaceSize, 300);
        remoteCacheStrategy = new RemoteCacheStrategy(backend, network, keySpaceSize);
        shardedCacheStrategy = new ShardedCacheStrategy(backend, 4); // 4 shards
        
        // Initialize metrics
        statelessMetrics = new BenchmarkMetrics("Stateless");
        localMetrics = new BenchmarkMetrics("LocalCache");
        remoteMetrics = new BenchmarkMetrics("RemoteCache");
        shardedMetrics = new BenchmarkMetrics("ShardedCache");
        
        // Pre-generate test keys with Zipf-like distribution
        // (simulates real-world access patterns with hot keys)
        testKeys = new String[100_000];
        for (int i = 0; i < testKeys.length; i++) {
            testKeys[i] = generateKey();
        }
        
        // Warm up caches
        warmupCaches();
    }
    
    private String generateKey() {
        // Zipf-like distribution: some keys are much more popular
        double rand = ThreadLocalRandom.current().nextDouble();
        int keyNum;
        if (rand < hitRateTarget) {
            // Hot keys: first 20% of key space gets 80% of traffic
            keyNum = ThreadLocalRandom.current().nextInt((int)(keySpaceSize * 0.2));
        } else {
            // Cold keys: remaining 80% of key space gets 20% of traffic
            keyNum = (int)(keySpaceSize * 0.2) + 
                     ThreadLocalRandom.current().nextInt((int)(keySpaceSize * 0.8));
        }
        return "key-" + keyNum;
    }
    
    private void warmupCaches() {
        BenchmarkMetrics dummy = new BenchmarkMetrics("warmup");
        
        // Warm up local cache
        for (int i = 0; i < Math.min(5000, keySpaceSize); i++) {
            localCacheStrategy.get("key-" + i, dummy);
        }
        
        // Warm up remote cache
        for (int i = 0; i < Math.min(5000, keySpaceSize); i++) {
            remoteCacheStrategy.get("key-" + i, dummy);
        }
        
        // Warm up sharded cache
        for (int i = 0; i < Math.min(5000, keySpaceSize); i++) {
            shardedCacheStrategy.get("key-" + i, dummy);
        }
    }
    
    private String nextKey() {
        String key = testKeys[keyIndex];
        keyIndex = (keyIndex + 1) % testKeys.length;
        return key;
    }
    
    // ==================== Benchmarks ====================
    
    @Benchmark
    public void stateless(Blackhole bh) {
        String key = nextKey();
        bh.consume(statelessStrategy.get(key, statelessMetrics));
    }
    
    @Benchmark
    public void localCache(Blackhole bh) {
        String key = nextKey();
        bh.consume(localCacheStrategy.get(key, localMetrics));
    }
    
    @Benchmark
    public void remoteCache(Blackhole bh) {
        String key = nextKey();
        bh.consume(remoteCacheStrategy.get(key, remoteMetrics));
    }
    
    @Benchmark
    public void shardedCache(Blackhole bh) {
        String key = nextKey();
        bh.consume(shardedCacheStrategy.get(key, shardedMetrics));
    }
    
    @TearDown(Level.Trial)
    public void tearDown() {
        System.out.println("\n\n========== DETAILED METRICS ==========\n");
        System.out.println(statelessMetrics);
        System.out.println(localMetrics);
        System.out.println(remoteMetrics);
        System.out.println(shardedMetrics);
        
        if (shardedCacheStrategy instanceof ShardedCacheStrategy) {
            System.out.println(((ShardedCacheStrategy) shardedCacheStrategy).getOverallStats());
        }
    }
}
