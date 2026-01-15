package com.benchmark.cache.simulator;

import com.benchmark.cache.model.CacheEntry;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Simulates network operations including latency and serialization.
 * 
 * This models what happens when using a remote cache like Redis:
 * 1. Serialize the request/response
 * 2. Network round-trip latency
 * 3. Deserialize the response
 * 
 * These are the overhead costs that Dicer eliminates by keeping
 * state local to the serving pod.
 */
public class NetworkSimulator {
    
    // Network latency parameters (in nanoseconds)
    private final long baseLatencyNanos;
    private final long latencyJitterNanos;
    
    // Serialization
    private final ThreadLocal<Kryo> kryoPool;
    private final ObjectMapper objectMapper;
    
    // Statistics
    private long serializationTimeNanos = 0;
    private long deserializationTimeNanos = 0;
    private long bytesTransferred = 0;
    private int operationCount = 0;
    
    /**
     * Creates a network simulator with configurable latency.
     * 
     * @param baseLatencyMicros Base network RTT in microseconds (e.g., 100-500 for same-DC)
     * @param latencyJitterMicros Latency jitter in microseconds
     */
    public NetworkSimulator(long baseLatencyMicros, long latencyJitterMicros) {
        this.baseLatencyNanos = baseLatencyMicros * 1000;
        this.latencyJitterNanos = latencyJitterMicros * 1000;
        
        // Thread-safe Kryo instances for serialization
        this.kryoPool = ThreadLocal.withInitial(() -> {
            Kryo kryo = new Kryo();
            kryo.setRegistrationRequired(false);
            kryo.register(CacheEntry.class);
            kryo.register(byte[].class);
            kryo.register(String[].class);
            return kryo;
        });
        
        this.objectMapper = new ObjectMapper();
    }
    
    /**
     * Default constructor with typical same-datacenter latency (200µs base).
     */
    public NetworkSimulator() {
        this(200, 100); // 200µs base, 100µs jitter
    }
    
    /**
     * Simulates a network round-trip with the given payload.
     * Returns total time spent (network + serialization).
     */
    public SerializationResult simulateRoundTrip(CacheEntry entry) {
        long startTime = System.nanoTime();
        
        // Serialize
        long serStart = System.nanoTime();
        byte[] serialized = serialize(entry);
        long serTime = System.nanoTime() - serStart;
        serializationTimeNanos += serTime;
        bytesTransferred += serialized.length;
        
        // Network latency
        simulateNetworkLatency();
        
        // Deserialize
        long deserStart = System.nanoTime();
        CacheEntry result = deserialize(serialized);
        long deserTime = System.nanoTime() - deserStart;
        deserializationTimeNanos += deserTime;
        
        operationCount++;
        
        long totalTime = System.nanoTime() - startTime;
        return new SerializationResult(result, serialized.length, serTime, deserTime, totalTime);
    }
    
    /**
     * Simulates only network latency without serialization.
     */
    public long simulateNetworkLatency() {
        long jitter = latencyJitterNanos > 0 
            ? ThreadLocalRandom.current().nextLong(latencyJitterNanos) 
            : 0;
        long totalDelay = baseLatencyNanos + jitter;
        
        // Busy-wait for accurate timing
        long deadline = System.nanoTime() + totalDelay;
        while (System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        
        return totalDelay;
    }
    
    /**
     * Serializes an entry using Kryo (fast binary serialization).
     */
    public byte[] serialize(CacheEntry entry) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
        try (Output output = new Output(baos)) {
            kryoPool.get().writeObject(output, entry);
        }
        return baos.toByteArray();
    }
    
    /**
     * Deserializes an entry from bytes.
     */
    public CacheEntry deserialize(byte[] data) {
        try (Input input = new Input(new ByteArrayInputStream(data))) {
            return kryoPool.get().readObject(input, CacheEntry.class);
        }
    }
    
    /**
     * Measures serialization overhead for a given entry.
     */
    public SerializationMetrics measureSerializationOverhead(CacheEntry entry, int iterations) {
        // Warmup
        for (int i = 0; i < 100; i++) {
            byte[] data = serialize(entry);
            deserialize(data);
        }
        
        // Measure
        long totalSerTime = 0;
        long totalDeserTime = 0;
        int totalBytes = 0;
        
        for (int i = 0; i < iterations; i++) {
            long start = System.nanoTime();
            byte[] data = serialize(entry);
            totalSerTime += System.nanoTime() - start;
            totalBytes += data.length;
            
            start = System.nanoTime();
            deserialize(data);
            totalDeserTime += System.nanoTime() - start;
        }
        
        return new SerializationMetrics(
            totalSerTime / iterations,
            totalDeserTime / iterations,
            totalBytes / iterations
        );
    }
    
    public long getBaseLatencyNanos() { return baseLatencyNanos; }
    public long getTotalSerializationTimeNanos() { return serializationTimeNanos; }
    public long getTotalDeserializationTimeNanos() { return deserializationTimeNanos; }
    public long getBytesTransferred() { return bytesTransferred; }
    public int getOperationCount() { return operationCount; }
    
    public void resetStats() {
        serializationTimeNanos = 0;
        deserializationTimeNanos = 0;
        bytesTransferred = 0;
        operationCount = 0;
    }
    
    /**
     * Result of a serialization round-trip.
     */
    public static class SerializationResult {
        public final CacheEntry entry;
        public final int bytes;
        public final long serializationNanos;
        public final long deserializationNanos;
        public final long totalNanos;
        
        public SerializationResult(CacheEntry entry, int bytes, 
                                   long serializationNanos, long deserializationNanos, 
                                   long totalNanos) {
            this.entry = entry;
            this.bytes = bytes;
            this.serializationNanos = serializationNanos;
            this.deserializationNanos = deserializationNanos;
            this.totalNanos = totalNanos;
        }
    }
    
    /**
     * Aggregated serialization metrics.
     */
    public static class SerializationMetrics {
        public final long avgSerializationNanos;
        public final long avgDeserializationNanos;
        public final int avgBytes;
        
        public SerializationMetrics(long avgSerializationNanos, 
                                    long avgDeserializationNanos, int avgBytes) {
            this.avgSerializationNanos = avgSerializationNanos;
            this.avgDeserializationNanos = avgDeserializationNanos;
            this.avgBytes = avgBytes;
        }
        
        @Override
        public String toString() {
            return String.format(
                "Serialization: %.2fµs, Deserialization: %.2fµs, Size: %d bytes",
                avgSerializationNanos / 1000.0,
                avgDeserializationNanos / 1000.0,
                avgBytes
            );
        }
    }
}
