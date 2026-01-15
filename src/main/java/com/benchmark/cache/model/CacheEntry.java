package com.benchmark.cache.model;

import java.io.Serializable;
import java.util.Objects;

/**
 * Represents a cached entity with various data fields.
 * Simulates real-world objects like user profiles, catalog entries, etc.
 * 
 * This is similar to what Databricks' Unity Catalog caches - metadata about
 * tables, schemas, and other data assets.
 */
public class CacheEntry implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private String name;
    private String description;
    private long createdAt;
    private long updatedAt;
    private byte[] payload;  // Simulates larger data blobs
    private String[] tags;
    private int version;

    /**
     * No-arg constructor required for Kryo serialization.
     */
    public CacheEntry() {
    }

    public CacheEntry(String id, String name, String description, 
                      long createdAt, long updatedAt, byte[] payload, 
                      String[] tags, int version) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.payload = payload;
        this.tags = tags;
        this.version = version;
    }

    /**
     * Creates a sample entry with configurable payload size.
     * Used to simulate the "overread" problem where stateless services
     * fetch large objects but only use small portions.
     */
    public static CacheEntry createSample(String id, int payloadSizeBytes) {
        byte[] payload = new byte[payloadSizeBytes];
        for (int i = 0; i < payloadSizeBytes; i++) {
            payload[i] = (byte) (i % 256);
        }
        
        return new CacheEntry(
            id,
            "Entity-" + id,
            "Description for entity " + id + " with detailed metadata information",
            System.currentTimeMillis(),
            System.currentTimeMillis(),
            payload,
            new String[]{"tag1", "tag2", "tag3", "category:" + (id.hashCode() % 10)},
            1
        );
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }
    public byte[] getPayload() { return payload; }
    public String[] getTags() { return tags; }
    public int getVersion() { return version; }

    /**
     * Returns approximate memory size of this entry.
     * Used for cache sizing and memory overhead calculations.
     */
    public int getApproximateSize() {
        int size = 8; // object header
        size += id.length() * 2;
        size += name.length() * 2;
        size += description.length() * 2;
        size += 16; // two longs
        size += payload != null ? payload.length : 0;
        size += tags != null ? tags.length * 40 : 0; // approximate string size
        size += 4; // int
        return size;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        CacheEntry that = (CacheEntry) o;
        return Objects.equals(id, that.id) && version == that.version;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, version);
    }

    @Override
    public String toString() {
        return "CacheEntry{id='" + id + "', name='" + name + "', version=" + version + "}";
    }
}
