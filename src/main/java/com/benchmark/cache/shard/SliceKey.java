package com.benchmark.cache.shard;

import com.google.common.hash.Hashing;

import java.nio.charset.StandardCharsets;

/**
 * SliceKey representation matching Dicer's model.
 * 
 * From Dicer documentation:
 * "SliceKey: The representation of an application key to Dicer. Applications 
 * map each key in their application key space to a SliceKey, and Dicer assigns 
 * ranges of the SliceKey space to resources. SliceKeys should be a hash of the 
 * application key to evenly distribute keys across the SliceKey space."
 * 
 * We use FarmHash (via Guava) as recommended by Dicer.
 */
public class SliceKey implements Comparable<SliceKey> {
    
    private final long hashValue;
    private final String originalKey;
    
    private SliceKey(String originalKey, long hashValue) {
        this.originalKey = originalKey;
        this.hashValue = hashValue;
    }
    
    /**
     * Creates a SliceKey from an application key using FarmHash.
     */
    public static SliceKey fromKey(String applicationKey) {
        long hash = Hashing.farmHashFingerprint64()
            .hashString(applicationKey, StandardCharsets.UTF_8)
            .asLong();
        return new SliceKey(applicationKey, hash);
    }
    
    /**
     * Creates a SliceKey with a specific hash value (for range boundaries).
     */
    public static SliceKey fromHash(long hashValue) {
        return new SliceKey(null, hashValue);
    }
    
    public long getHashValue() {
        return hashValue;
    }
    
    public String getOriginalKey() {
        return originalKey;
    }
    
    /**
     * Returns the hash value as an unsigned long for range comparisons.
     */
    public long getUnsignedHash() {
        return hashValue;
    }
    
    /**
     * Checks if this key falls within a range [start, end).
     */
    public boolean inRange(SliceKey start, SliceKey end) {
        long key = this.hashValue;
        long rangeStart = start.hashValue;
        long rangeEnd = end.hashValue;
        
        if (rangeStart <= rangeEnd) {
            // Normal range
            return key >= rangeStart && key < rangeEnd;
        } else {
            // Wrapping range (e.g., end of hash space to beginning)
            return key >= rangeStart || key < rangeEnd;
        }
    }
    
    @Override
    public int compareTo(SliceKey other) {
        return Long.compareUnsigned(this.hashValue, other.hashValue);
    }
    
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        SliceKey sliceKey = (SliceKey) o;
        return hashValue == sliceKey.hashValue;
    }
    
    @Override
    public int hashCode() {
        return Long.hashCode(hashValue);
    }
    
    @Override
    public String toString() {
        return String.format("SliceKey[hash=%d, key=%s]", hashValue, originalKey);
    }
}
