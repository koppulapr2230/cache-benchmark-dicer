package com.benchmark.cache.strategy;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.model.CacheEntry;
import com.benchmark.cache.simulator.BackendSimulator;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.Optional;

/**
 * Redis cache strategy using actual Redis connection.
 * 
 * This demonstrates the real-world overhead of using Redis:
 * 1. Network round-trip latency to Redis server
 * 2. Serialization/deserialization of objects
 * 3. The "overread" problem - fetching full objects
 * 
 * From Dicer documentation:
 * "Network Latency: Every request still pays the 'tax' of network hops 
 * to the caching layer."
 * "CPU Overhead: Significant cycles are wasted on (de)serialization."
 */
public class RedisCacheStrategy implements CacheStrategy {
    
    private final BackendSimulator backend;
    private final JedisPool jedisPool;
    private final ThreadLocal<Kryo> kryoPool;
    private final int ttlSeconds;
    private final String keyPrefix;
    
    // Statistics
    private volatile long cacheSize = 0;
    
    /**
     * Creates a Redis cache strategy with connection to actual Redis.
     * 
     * @param backend Backend database simulator (for cache misses)
     * @param redisHost Redis server hostname
     * @param redisPort Redis server port
     * @param ttlSeconds TTL for cached entries
     */
    public RedisCacheStrategy(BackendSimulator backend, String redisHost, int redisPort, int ttlSeconds) {
        this.backend = backend;
        this.ttlSeconds = ttlSeconds;
        this.keyPrefix = "bench:";
        
        // Configure connection pool
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(128);
        poolConfig.setMaxIdle(32);
        poolConfig.setMinIdle(8);
        poolConfig.setTestOnBorrow(true);
        poolConfig.setTestOnReturn(true);
        poolConfig.setTestWhileIdle(true);
        poolConfig.setMaxWait(Duration.ofMillis(2000));
        
        this.jedisPool = new JedisPool(poolConfig, redisHost, redisPort);
        
        // Thread-safe Kryo for serialization
        this.kryoPool = ThreadLocal.withInitial(() -> {
            Kryo kryo = new Kryo();
            kryo.setRegistrationRequired(false);
            kryo.register(CacheEntry.class);
            kryo.register(byte[].class);
            kryo.register(String[].class);
            return kryo;
        });
        
        // Test connection
        testConnection();
    }
    
    /**
     * Constructor with default Redis port.
     */
    public RedisCacheStrategy(BackendSimulator backend, String redisHost) {
        this(backend, redisHost, 6379, 300);
    }
    
    /**
     * Constructor using environment variables.
     */
    public RedisCacheStrategy(BackendSimulator backend) {
        this(backend, 
             System.getenv().getOrDefault("REDIS_HOST", "localhost"),
             Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379")),
             300);
    }
    
    private void testConnection() {
        try (Jedis jedis = jedisPool.getResource()) {
            String pong = jedis.ping();
            System.out.println("Redis connection established: " + pong);
        } catch (Exception e) {
            System.err.println("Warning: Could not connect to Redis: " + e.getMessage());
        }
    }
    
    @Override
    public String getName() {
        return "REDIS CACHE (Real)";
    }
    
    @Override
    public String getDescription() {
        return "Real Redis cache with actual network latency and serialization. " +
               "Demonstrates the overhead that Dicer eliminates.";
    }
    
    @Override
    public Optional<CacheEntry> get(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        String redisKey = keyPrefix + key;
        
        try (Jedis jedis = jedisPool.getResource()) {
            // Network round-trip to Redis
            long networkStart = System.nanoTime();
            byte[] cached = jedis.get(redisKey.getBytes());
            long networkTime = System.nanoTime() - networkStart;
            metrics.recordNetworkLatency(networkTime);
            
            if (cached != null) {
                // Cache hit - deserialize
                long deserStart = System.nanoTime();
                CacheEntry entry = deserialize(cached);
                long deserTime = System.nanoTime() - deserStart;
                metrics.recordSerializationTime(deserTime);
                
                long elapsed = System.nanoTime() - startTime;
                metrics.recordLatency(elapsed);
                metrics.recordCacheHit();
                metrics.recordBytesTransferred(cached.length);
                
                // Record overread - we fetched the whole object
                if (entry.getPayload() != null) {
                    metrics.recordOverreadBytes(entry.getPayload().length / 2);
                }
                
                return Optional.of(entry);
            }
            
            // Cache miss - fetch from backend
            metrics.recordCacheMiss();
            CacheEntry entry = backend.fetch(key);
            
            // Serialize and store in Redis
            long serStart = System.nanoTime();
            byte[] serialized = serialize(entry);
            long serTime = System.nanoTime() - serStart;
            metrics.recordSerializationTime(serTime);
            
            // Another network round-trip to store
            long storeStart = System.nanoTime();
            jedis.setex(redisKey.getBytes(), ttlSeconds, serialized);
            metrics.recordNetworkLatency(System.nanoTime() - storeStart);
            
            cacheSize++;
            
            long elapsed = System.nanoTime() - startTime;
            metrics.recordLatency(elapsed);
            metrics.recordBytesTransferred(serialized.length + entry.getApproximateSize());
            
            return Optional.of(entry);
            
        } catch (Exception e) {
            // Redis unavailable - fall back to backend
            metrics.recordCacheMiss();
            CacheEntry entry = backend.fetch(key);
            metrics.recordLatency(System.nanoTime() - startTime);
            return Optional.of(entry);
        }
    }
    
    @Override
    public void put(String key, CacheEntry entry, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        String redisKey = keyPrefix + key;
        
        try (Jedis jedis = jedisPool.getResource()) {
            // Serialize
            long serStart = System.nanoTime();
            byte[] serialized = serialize(entry);
            metrics.recordSerializationTime(System.nanoTime() - serStart);
            
            // Network round-trip to store
            long networkStart = System.nanoTime();
            jedis.setex(redisKey.getBytes(), ttlSeconds, serialized);
            metrics.recordNetworkLatency(System.nanoTime() - networkStart);
            
            cacheSize++;
            
            // Also write to backend
            backend.store(key, entry);
            
            metrics.recordLatency(System.nanoTime() - startTime);
            metrics.recordBytesTransferred(serialized.length);
            
        } catch (Exception e) {
            // Redis unavailable - write to backend only
            backend.store(key, entry);
            metrics.recordLatency(System.nanoTime() - startTime);
        }
    }
    
    @Override
    public void invalidate(String key, BenchmarkMetrics metrics) {
        long startTime = System.nanoTime();
        String redisKey = keyPrefix + key;
        
        try (Jedis jedis = jedisPool.getResource()) {
            long networkStart = System.nanoTime();
            jedis.del(redisKey);
            metrics.recordNetworkLatency(System.nanoTime() - networkStart);
        } catch (Exception e) {
            // Ignore Redis errors
        }
        
        backend.delete(key);
        metrics.recordLatency(System.nanoTime() - startTime);
    }
    
    @Override
    public long size() {
        try (Jedis jedis = jedisPool.getResource()) {
            return jedis.dbSize();
        } catch (Exception e) {
            return cacheSize;
        }
    }
    
    @Override
    public void clear() {
        try (Jedis jedis = jedisPool.getResource()) {
            // Only clear keys with our prefix
            var keys = jedis.keys(keyPrefix + "*");
            if (!keys.isEmpty()) {
                jedis.del(keys.toArray(new String[0]));
            }
        } catch (Exception e) {
            // Ignore
        }
        cacheSize = 0;
    }
    
    @Override
    public void warmup() {
        System.out.println("Warming up Redis cache...");
        BenchmarkMetrics dummy = new BenchmarkMetrics("warmup");
        for (int i = 0; i < 1000; i++) {
            get("warmup-key-" + i, dummy);
        }
    }
    
    @Override
    public void shutdown() {
        if (jedisPool != null && !jedisPool.isClosed()) {
            jedisPool.close();
        }
    }
    
    private byte[] serialize(CacheEntry entry) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
        try (Output output = new Output(baos)) {
            kryoPool.get().writeObject(output, entry);
        }
        return baos.toByteArray();
    }
    
    private CacheEntry deserialize(byte[] data) {
        try (Input input = new Input(new ByteArrayInputStream(data))) {
            return kryoPool.get().readObject(input, CacheEntry.class);
        }
    }
    
    /**
     * Returns Redis connection info for debugging.
     */
    public String getConnectionInfo() {
        try (Jedis jedis = jedisPool.getResource()) {
            return jedis.info("server");
        } catch (Exception e) {
            return "Not connected: " + e.getMessage();
        }
    }
}
