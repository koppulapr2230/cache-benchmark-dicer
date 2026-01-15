package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.BackendSimulator;
import com.benchmark.cache.simulator.NetworkSimulator;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remote cache strategy simulating Redis/Memcached.
 * 
 * This represents the common "add a cache layer" solution to stateless
 * performance problems. While better than no cache, it still has the 
 * fundamental issues that Dicer addresses:
 * 
 * From Dicer documentation:
 * 1. "Network Latency: Every request still pays the 'tax' of network hops 
 *     to the caching layer."
 * 2. "CPU Overhead: Significant cycles are wasted on (de)serialization 
 *     as data moves between the cache and the application."
 * 3. "The Overread Problem: Stateless services often fetch entire objects 
 *     or large blobs from the cache only to use a small fraction of the data."
 */
public class RemoteCacheStrategy implements CacheStrategy {
    
    private final BackendSimulator backend;
    private final NetworkSimulator network;
    private final ConcurrentHashMap<String, byte[]> remoteCache = new ConcurrentHashMap<>();
    private final long maxSize;
    
    public RemoteCacheStrategy(BackendSimulator backend, NetworkSimulator network, long maxSize) {
        this.backend = backend;
        this.network = network;
        this.maxSize = maxSize;
    }
    
    public RemoteCacheStrategy(BackendSimulator backend) {
        this(backend, new NetworkSimulator(), 100_000);
    }
    
    @Override
    public String getName() {
        return "REMOTE CACHE (Redis-style)";
    }
    
    @Override
    public String getDescription() {
        return "Remote cache with network latency and serialization overhead.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        // Simulate network round-trip to remote cache
        long networkStart = System.nanoTime();
        network.simulateNetworkLatency();
        metrics.recordNetworkLatency(System.nanoTime() - networkStart);
        
        byte[] cachedData = remoteCache.get(key);
        
        if (cachedData != null) {
            long deserStart = System.nanoTime();
            CacheEntry entry = network.deserialize(cachedData);
            metrics.recordSerializationTime(System.nanoTime() - deserStart);
            
            metrics.recordLatency(System.nanoTime() - startTime);
            metrics.recordCacheHit();
            metrics.recordBytesTransferred(cachedData.length);
            metrics.recordOverreadBytes(entry.getPayload().length / 2);
            
            return Optional.of(entry);
        }
        
        metrics.recordCacheMiss();
        CacheEntry entry = backend.fetch(key);
        
        long serStart = System.nanoTime();
        byte[] serialized = network.serialize(entry);
        metrics.recordSerializationTime(System.nanoTime() - serStart);
        
        network.simulateNetworkLatency();
        metrics.recordNetworkLatency(network.getBaseLatencyNanos());
        
        if (remoteCache.size() < maxSize) {
            remoteCache.put(key, serialized);
        }
        
        metrics.recordLatency(System.nanoTime() - startTime);
        metrics.recordBytesTransferred(serialized.length + entry.getApproximateSize());
        
        return Optional.of(entry);
    }
    
    @Override
    public void put(String key, CacheEntry entry, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        
        long serStart = System.nanoTime();
        byte[] serialized = network.serialize(entry);
        metrics.recordSerializationTime(System.nanoTime() - serStart);
        
        network.simulateNetworkLatency();
        metrics.recordNetworkLatency(network.getBaseLatencyNanos());
        
        if (remoteCache.size() < maxSize) {
            remoteCache.put(key, serialized);
        }
        
        backend.store(key, entry);
        metrics.recordLatency(System.nanoTime() - startTime);
        metrics.recordBytesTransferred(serialized.length);
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        network.simulateNetworkLatency();
        metrics.recordNetworkLatency(network.getBaseLatencyNanos());
        remoteCache.remove(key);
        backend.delete(key);
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() { return remoteCache.size(); }
    
    @Override
    public void clear() { remoteCache.clear(); }
    
    @Override
    public void warmup() {
        for (int i = 0; i < Math.min(1000, maxSize); i++) {
            String key = "warmup-key-" + i;
            CacheEntry entry = backend.fetch(key);
            remoteCache.put(key, network.serialize(entry));
        }
    }
}
