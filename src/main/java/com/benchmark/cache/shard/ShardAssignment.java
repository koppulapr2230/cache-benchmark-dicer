package com.benchmark.cache.shard;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ShardAssignment manages the mapping of slices to pods.
 * 
 * From Dicer documentation:
 * "Assignment: A complete set of non-overlapping slices which cover the full 
 * key space from "" to inf, where each slice is assigned to one or more resources."
 * 
 * In production Dicer, the Assigner service continuously updates assignments
 * based on health and load signals. This class simulates that behavior for
 * benchmarking purposes.
 */
public class ShardAssignment {
    
    private final List<Slice> slices;
    private final Map<String, List<Slice>> podToSlices;
    private final AtomicLong version;
    
    // Load tracking per slice (for hot key detection simulation)
    private final ConcurrentHashMap<Long, AtomicLong> sliceLoadCounters;
    
    public ShardAssignment(int numPods) {
        this.slices = new ArrayList<>();
        this.podToSlices = new HashMap<>();
        this.version = new AtomicLong(1);
        this.sliceLoadCounters = new ConcurrentHashMap<>();
        
        initializeUniformAssignment(numPods);
    }
    
    /**
     * Initializes a uniform assignment across pods.
     */
    private void initializeUniformAssignment(int numPods) {
        // Create pod identifiers
        List<String> pods = new ArrayList<>();
        for (int i = 0; i < numPods; i++) {
            pods.add("pod-" + i);
            podToSlices.put("pod-" + i, new ArrayList<>());
        }
        
        // Divide key space evenly
        long rangeSize = Long.divideUnsigned(-1L, numPods); // Unsigned division of max value
        
        for (int i = 0; i < numPods; i++) {
            long start = Long.MIN_VALUE + (i * rangeSize);
            long end = (i == numPods - 1) ? Long.MAX_VALUE : start + rangeSize;
            
            String pod = pods.get(i);
            Slice slice = new Slice(start, end, List.of(pod));
            slices.add(slice);
            podToSlices.get(pod).add(slice);
            sliceLoadCounters.put(start, new AtomicLong(0));
        }
        
        // Sort slices by start hash for binary search
        slices.sort(Comparator.comparingLong(Slice::getStartHash));
    }
    
    /**
     * Finds the slice that owns a given key.
     */
    public Slice findSlice(SliceKey key) {
        long hash = key.getHashValue();
        
        // Binary search for the owning slice
        int low = 0;
        int high = slices.size() - 1;
        
        while (low <= high) {
            int mid = (low + high) >>> 1;
            Slice slice = slices.get(mid);
            
            if (slice.contains(key)) {
                return slice;
            }
            
            if (hash < slice.getStartHash()) {
                high = mid - 1;
            } else {
                low = mid + 1;
            }
        }
        
        // Fallback to linear search if binary search fails
        for (Slice slice : slices) {
            if (slice.contains(key)) {
                return slice;
            }
        }
        
        // Should never happen with proper assignment
        return slices.get(0);
    }
    
    /**
     * Routes a key to the appropriate pod.
     * This is what Clerk does in Dicer.
     */
    public String routeKey(String applicationKey) {
        SliceKey sliceKey = SliceKey.fromKey(applicationKey);
        Slice slice = findSlice(sliceKey);
        return slice.getPrimaryPod();
    }
    
    /**
     * Routes a key with load balancing across replicas.
     */
    public String routeKeyWithLoadBalancing(String applicationKey, int requestId) {
        SliceKey sliceKey = SliceKey.fromKey(applicationKey);
        Slice slice = findSlice(sliceKey);
        return slice.getReplicaPod(requestId);
    }
    
    /**
     * Records load for a key (used for hot key detection).
     */
    public void recordLoad(String applicationKey) {
        SliceKey sliceKey = SliceKey.fromKey(applicationKey);
        Slice slice = findSlice(sliceKey);
        AtomicLong counter = sliceLoadCounters.get(slice.getStartHash());
        if (counter != null) {
            counter.incrementAndGet();
        }
    }
    
    /**
     * Returns slices assigned to a specific pod.
     */
    public List<Slice> getSlicesForPod(String podId) {
        return podToSlices.getOrDefault(podId, Collections.emptyList());
    }
    
    /**
     * Checks if this pod owns the given key.
     * This is what Slicelet does in Dicer.
     */
    public boolean isPodOwner(String podId, String applicationKey) {
        String owner = routeKey(applicationKey);
        return podId.equals(owner);
    }
    
    /**
     * Returns all pod identifiers.
     */
    public Set<String> getAllPods() {
        return podToSlices.keySet();
    }
    
    /**
     * Returns the total number of slices.
     */
    public int getNumSlices() {
        return slices.size();
    }
    
    /**
     * Returns the current assignment version.
     */
    public long getVersion() {
        return version.get();
    }
    
    /**
     * Simulates a rebalancing event (like Dicer does during scaling).
     */
    public void rebalance() {
        version.incrementAndGet();
        // In a real implementation, this would redistribute slices
        // based on load metrics
    }
    
    /**
     * Gets load statistics for each slice.
     */
    public Map<Long, Long> getLoadStats() {
        Map<Long, Long> stats = new HashMap<>();
        sliceLoadCounters.forEach((k, v) -> stats.put(k, v.get()));
        return stats;
    }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("ShardAssignment v").append(version.get()).append(":\n");
        for (Map.Entry<String, List<Slice>> entry : podToSlices.entrySet()) {
            sb.append("  ").append(entry.getKey()).append(": ")
              .append(entry.getValue().size()).append(" slices\n");
        }
        return sb.toString();
    }
}
