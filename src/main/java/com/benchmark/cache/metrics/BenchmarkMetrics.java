package com.benchmark.cache.metrics;

import org.HdrHistogram.Histogram;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Comprehensive metrics collection for cache benchmark evaluation.
 * 
 * Tracks all the metrics mentioned in Dicer's motivation:
 * - Latency (p50, p95, p99) for network and serialization overhead
 * - Cache hit rates for evaluating effectiveness
 * - Throughput for overall performance
 * - Serialization costs (the CPU overhead Dicer eliminates)
 * - Network hops (the "tax" stateless architectures pay)
 */
public class BenchmarkMetrics {
    
    private final String strategyName;
    
    // Latency tracking with HdrHistogram for accurate percentiles
    private final Histogram latencyHistogram;
    private final Histogram serializationHistogram;
    private final Histogram networkLatencyHistogram;
    
    // Counters
    private final LongAdder totalOperations = new LongAdder();
    private final LongAdder cacheHits = new LongAdder();
    private final LongAdder cacheMisses = new LongAdder();
    private final LongAdder networkHops = new LongAdder();
    private final LongAdder serializationCount = new LongAdder();
    private final LongAdder bytesTransferred = new LongAdder();
    private final LongAdder overreadBytes = new LongAdder(); // Data fetched but not used
    
    // Timing
    private final AtomicLong startTime = new AtomicLong();
    private final AtomicLong endTime = new AtomicLong();
    
    public BenchmarkMetrics(String strategyName) {
        this.strategyName = strategyName;
        // 1 microsecond to 10 seconds range, 3 significant digits
        this.latencyHistogram = new Histogram(1, 10_000_000_000L, 3);
        this.serializationHistogram = new Histogram(1, 10_000_000_000L, 3);
        this.networkLatencyHistogram = new Histogram(1, 10_000_000_000L, 3);
    }
    
    public void start() {
        startTime.set(System.nanoTime());
    }
    
    public void stop() {
        endTime.set(System.nanoTime());
    }
    
    public void recordLatency(long nanos) {
        latencyHistogram.recordValue(Math.max(1, nanos));
        totalOperations.increment();
    }
    
    public void recordSerializationTime(long nanos) {
        serializationHistogram.recordValue(Math.max(1, nanos));
        serializationCount.increment();
    }
    
    public void recordNetworkLatency(long nanos) {
        networkLatencyHistogram.recordValue(Math.max(1, nanos));
        networkHops.increment();
    }
    
    public void recordCacheHit() {
        cacheHits.increment();
    }
    
    public void recordCacheMiss() {
        cacheMisses.increment();
    }
    
    public void recordBytesTransferred(long bytes) {
        bytesTransferred.add(bytes);
    }
    
    public void recordOverreadBytes(long bytes) {
        overreadBytes.add(bytes);
    }
    
    // Getters
    public String getStrategyName() { return strategyName; }
    
    public long getTotalOperations() { return totalOperations.sum(); }
    
    public double getCacheHitRate() {
        long hits = cacheHits.sum();
        long total = hits + cacheMisses.sum();
        return total > 0 ? (double) hits / total : 0.0;
    }
    
    public long getP50LatencyNanos() { return latencyHistogram.getValueAtPercentile(50); }
    public long getP95LatencyNanos() { return latencyHistogram.getValueAtPercentile(95); }
    public long getP99LatencyNanos() { return latencyHistogram.getValueAtPercentile(99); }
    public long getP999LatencyNanos() { return latencyHistogram.getValueAtPercentile(99.9); }
    public double getMeanLatencyNanos() { return latencyHistogram.getMean(); }
    
    public long getP50SerializationNanos() { return serializationHistogram.getValueAtPercentile(50); }
    public long getP99SerializationNanos() { return serializationHistogram.getValueAtPercentile(99); }
    
    public long getP50NetworkLatencyNanos() { return networkLatencyHistogram.getValueAtPercentile(50); }
    public long getP99NetworkLatencyNanos() { return networkLatencyHistogram.getValueAtPercentile(99); }
    
    public long getNetworkHops() { return networkHops.sum(); }
    public long getSerializationCount() { return serializationCount.sum(); }
    public long getBytesTransferred() { return bytesTransferred.sum(); }
    public long getOverreadBytes() { return overreadBytes.sum(); }
    
    public double getThroughputOpsPerSec() {
        long durationNanos = endTime.get() - startTime.get();
        if (durationNanos <= 0) return 0;
        return (double) totalOperations.sum() / (durationNanos / 1_000_000_000.0);
    }
    
    public long getDurationMs() {
        return (endTime.get() - startTime.get()) / 1_000_000;
    }
    
    /**
     * Calculates the "serialization tax" - percentage of time spent on serialization.
     */
    public double getSerializationOverheadPercent() {
        if (getTotalOperations() == 0) return 0;
        double totalSerTime = serializationHistogram.getMean() * serializationCount.sum();
        double totalOpTime = latencyHistogram.getMean() * getTotalOperations();
        return totalOpTime > 0 ? (totalSerTime / totalOpTime) * 100 : 0;
    }
    
    /**
     * Calculates the "overread ratio" - how much unnecessary data was fetched.
     */
    public double getOverreadRatio() {
        long total = bytesTransferred.sum();
        return total > 0 ? (double) overreadBytes.sum() / total : 0;
    }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("\n╔══════════════════════════════════════════════════════════════════╗\n");
        sb.append(String.format("║  BENCHMARK RESULTS: %-44s║\n", strategyName));
        sb.append("╠══════════════════════════════════════════════════════════════════╣\n");
        
        // Latency section
        sb.append("║  LATENCY (microseconds)                                          ║\n");
        sb.append(String.format("║    P50: %,12.2f µs    P95: %,12.2f µs                  ║\n", 
            getP50LatencyNanos() / 1000.0, getP95LatencyNanos() / 1000.0));
        sb.append(String.format("║    P99: %,12.2f µs    P99.9: %,10.2f µs                  ║\n", 
            getP99LatencyNanos() / 1000.0, getP999LatencyNanos() / 1000.0));
        sb.append(String.format("║    Mean: %,11.2f µs                                        ║\n", 
            getMeanLatencyNanos() / 1000.0));
        
        sb.append("╠══════════════════════════════════════════════════════════════════╣\n");
        
        // Throughput & Cache section
        sb.append("║  THROUGHPUT & CACHE                                              ║\n");
        sb.append(String.format("║    Operations: %,15d    Throughput: %,12.0f ops/s   ║\n", 
            getTotalOperations(), getThroughputOpsPerSec()));
        sb.append(String.format("║    Cache Hit Rate: %6.2f%%                                      ║\n", 
            getCacheHitRate() * 100));
        
        sb.append("╠══════════════════════════════════════════════════════════════════╣\n");
        
        // Overhead section (what Dicer eliminates)
        sb.append("║  OVERHEAD (problems Dicer solves)                                ║\n");
        sb.append(String.format("║    Network Hops: %,13d    Bytes Transferred: %,10d ║\n", 
            getNetworkHops(), getBytesTransferred()));
        sb.append(String.format("║    Serializations: %,11d    Ser. Overhead: %6.2f%%           ║\n", 
            getSerializationCount(), getSerializationOverheadPercent()));
        sb.append(String.format("║    Overread Bytes: %,11d    Overread Ratio: %6.2f%%           ║\n", 
            getOverreadBytes(), getOverreadRatio() * 100));
        
        sb.append("╚══════════════════════════════════════════════════════════════════╝\n");
        
        return sb.toString();
    }
    
    /**
     * Returns a CSV-formatted line for exporting results.
     */
    public String toCsv() {
        return String.format("%s,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.4f,%d,%d,%.2f,%.4f",
            strategyName,
            getTotalOperations(),
            getThroughputOpsPerSec(),
            getP50LatencyNanos() / 1000.0,
            getP95LatencyNanos() / 1000.0,
            getP99LatencyNanos() / 1000.0,
            getMeanLatencyNanos() / 1000.0,
            getCacheHitRate(),
            getNetworkHops(),
            getSerializationCount(),
            getSerializationOverheadPercent(),
            getOverreadRatio()
        );
    }
    
    public static String getCsvHeader() {
        return "Strategy,TotalOps,Throughput,P50_us,P95_us,P99_us,Mean_us,HitRate,NetworkHops,Serializations,SerOverhead%,OverreadRatio";
    }
}
