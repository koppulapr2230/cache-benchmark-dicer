package com.benchmark.cache.shard;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A Slice represents a contiguous range of SliceKeys assigned to one or more pods.
 * 
 * From Dicer documentation:
 * "Slice: To scale to applications with millions or billions of keys, Dicer 
 * operates on key ranges rather than individual keys. It partitions the SliceKey 
 * space into contiguous ranges, called slices, and assigns these slices to resources."
 * 
 * Dicer dynamically "splits, merges, replicates, and reassigns Slices in response 
 * to application health and load signals."
 */
public class Slice {
    
    private final long startHash;  // Inclusive
    private final long endHash;    // Exclusive
    private final List<String> assignedPods;
    private final boolean isHotKey;  // True if this slice was isolated for a hot key
    
    public Slice(long startHash, long endHash, List<String> assignedPods) {
        this(startHash, endHash, assignedPods, false);
    }
    
    public Slice(long startHash, long endHash, List<String> assignedPods, boolean isHotKey) {
        this.startHash = startHash;
        this.endHash = endHash;
        this.assignedPods = new ArrayList<>(assignedPods);
        this.isHotKey = isHotKey;
    }
    
    /**
     * Creates a slice covering a portion of the hash space.
     */
    public static Slice create(int sliceIndex, int totalSlices, String assignedPod) {
        long rangeSize = Long.MAX_VALUE / totalSlices;
        long start = Long.MIN_VALUE + (sliceIndex * rangeSize);
        long end = (sliceIndex == totalSlices - 1) ? Long.MAX_VALUE : start + rangeSize;
        return new Slice(start, end, List.of(assignedPod));
    }
    
    /**
     * Checks if a SliceKey falls within this slice.
     */
    public boolean contains(SliceKey key) {
        long hash = key.getHashValue();
        if (startHash <= endHash) {
            return hash >= startHash && hash < endHash;
        } else {
            // Wrapping range
            return hash >= startHash || hash < endHash;
        }
    }
    
    /**
     * Returns the primary pod for this slice.
     * For replicated slices, returns the first pod (could implement round-robin).
     */
    public String getPrimaryPod() {
        return assignedPods.isEmpty() ? null : assignedPods.get(0);
    }
    
    /**
     * Returns a random replica pod for load distribution.
     */
    public String getReplicaPod(int requestId) {
        if (assignedPods.isEmpty()) return null;
        return assignedPods.get(Math.abs(requestId) % assignedPods.size());
    }
    
    /**
     * Returns all assigned pods (for replicated slices).
     */
    public List<String> getAssignedPods() {
        return assignedPods;
    }
    
    /**
     * Returns the replication factor of this slice.
     */
    public int getReplicationFactor() {
        return assignedPods.size();
    }
    
    public long getStartHash() {
        return startHash;
    }
    
    public long getEndHash() {
        return endHash;
    }
    
    public boolean isHotKey() {
        return isHotKey;
    }
    
    /**
     * Splits this slice into two at the midpoint.
     */
    public List<Slice> split() {
        long mid = startHash + ((endHash - startHash) / 2);
        return List.of(
            new Slice(startHash, mid, assignedPods),
            new Slice(mid, endHash, assignedPods)
        );
    }
    
    /**
     * Creates a replicated version of this slice with additional pods.
     */
    public Slice withAdditionalReplica(String pod) {
        List<String> newPods = new ArrayList<>(assignedPods);
        if (!newPods.contains(pod)) {
            newPods.add(pod);
        }
        return new Slice(startHash, endHash, newPods, isHotKey);
    }
    
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Slice slice = (Slice) o;
        return startHash == slice.startHash && endHash == slice.endHash;
    }
    
    @Override
    public int hashCode() {
        return Objects.hash(startHash, endHash);
    }
    
    @Override
    public String toString() {
        return String.format("Slice[%d-%d, pods=%s, hot=%s]", 
            startHash, endHash, assignedPods, isHotKey);
    }
}
