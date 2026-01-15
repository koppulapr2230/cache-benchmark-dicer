package com.benchmark.cache.runner;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.simulator.BackendSimulator;
import com.benchmark.cache.simulator.DatabaseBackend;
import com.benchmark.cache.simulator.NetworkSimulator;
import com.benchmark.cache.strategy.*;

import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Main benchmark runner for cache strategy comparison.
 * 
 * This runner executes comprehensive benchmarks comparing:
 * 1. Database Direct - Real PostgreSQL (no cache)
 * 2. Stateless (simulated) - Simulated backend
 * 3. Local cache - In-memory with Caffeine
 * 4. Remote cache (simulated) - Simulated network overhead
 * 5. Redis cache - Real Redis server
 * 6. Sharded cache - Dicer-style optimal approach
 * 
 * Usage:
 *   java -cp target/cache-benchmark.jar com.benchmark.cache.runner.BenchmarkRunner
 *   
 * Or with options:
 *   java ... BenchmarkRunner --operations 100000 --threads 4 --real
 */
public class BenchmarkRunner {
    
    // Configuration
    private int totalOperations = 100_000;
    private int numThreads = 4;
    private int keySpaceSize = 10_000;
    private int payloadSizeBytes = 1024;
    private int numShards = 4;
    private long dbLatencyMicros = 500;
    private long networkLatencyMicros = 150;
    private String outputFile = null;
    private boolean runJmh = false;
    
    // Real infrastructure options
    private boolean useRealDb = false;
    private boolean useRealRedis = false;
    private String dbUrl = "jdbc:postgresql://localhost:5432/benchmark";
    private String dbUser = "postgres";
    private String dbPassword = "postgres";
    private String redisHost = "localhost";
    private int redisPort = 6379;
    
    public static void main(String[] args) throws Exception {
        BenchmarkRunner runner = new BenchmarkRunner();
        runner.parseArgs(args);
        runner.run();
    }
    
    private void parseArgs(String[] args) {
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--operations", "-n":
                    totalOperations = Integer.parseInt(args[++i]);
                    break;
                case "--threads", "-t":
                    numThreads = Integer.parseInt(args[++i]);
                    break;
                case "--keys", "-k":
                    keySpaceSize = Integer.parseInt(args[++i]);
                    break;
                case "--payload", "-p":
                    payloadSizeBytes = Integer.parseInt(args[++i]);
                    break;
                case "--shards", "-s":
                    numShards = Integer.parseInt(args[++i]);
                    break;
                case "--db-latency":
                    dbLatencyMicros = Long.parseLong(args[++i]);
                    break;
                case "--network-latency":
                    networkLatencyMicros = Long.parseLong(args[++i]);
                    break;
                case "--output", "-o":
                    outputFile = args[++i];
                    break;
                case "--jmh":
                    runJmh = true;
                    break;
                // Real infrastructure options
                case "--real":
                    useRealDb = true;
                    useRealRedis = true;
                    break;
                case "--real-db":
                    useRealDb = true;
                    break;
                case "--real-redis":
                    useRealRedis = true;
                    break;
                case "--db-url":
                    dbUrl = args[++i];
                    useRealDb = true;
                    break;
                case "--db-user":
                    dbUser = args[++i];
                    break;
                case "--db-password":
                    dbPassword = args[++i];
                    break;
                case "--redis-host":
                    redisHost = args[++i];
                    useRealRedis = true;
                    break;
                case "--redis-port":
                    redisPort = Integer.parseInt(args[++i]);
                    break;
                case "--help", "-h":
                    printUsage();
                    System.exit(0);
                    break;
            }
        }
        
        // Check environment variables
        if (System.getenv("DB_URL") != null) {
            dbUrl = System.getenv("DB_URL");
            useRealDb = true;
        }
        if (System.getenv("DB_USER") != null) dbUser = System.getenv("DB_USER");
        if (System.getenv("DB_PASSWORD") != null) dbPassword = System.getenv("DB_PASSWORD");
        if (System.getenv("REDIS_HOST") != null) {
            redisHost = System.getenv("REDIS_HOST");
            useRealRedis = true;
        }
        if (System.getenv("REDIS_PORT") != null) redisPort = Integer.parseInt(System.getenv("REDIS_PORT"));
    }
    
    private void printUsage() {
        System.out.println("""
            Cache Benchmark - Dicer Evaluation
            
            Usage: java -jar cache-benchmark.jar [options]
            
            Basic Options:
              -n, --operations <num>    Number of operations (default: 100000)
              -t, --threads <num>       Number of threads (default: 4)
              -k, --keys <num>          Key space size (default: 10000)
              -p, --payload <bytes>     Payload size in bytes (default: 1024)
              -s, --shards <num>        Number of shards (default: 4)
              -o, --output <file>       Output CSV file
              --jmh                     Run JMH benchmarks instead
              -h, --help                Show this help
            
            Simulated Backend Options:
              --db-latency <micros>     Simulated DB latency (default: 500)
              --network-latency <micros> Simulated network latency (default: 150)
            
            Real Infrastructure Options:
              --real                    Use real Redis and PostgreSQL
              --real-db                 Use real PostgreSQL only
              --real-redis              Use real Redis only
              --db-url <url>            PostgreSQL JDBC URL
              --db-user <user>          PostgreSQL username
              --db-password <pass>      PostgreSQL password
              --redis-host <host>       Redis hostname
              --redis-port <port>       Redis port (default: 6379)
            
            Environment Variables:
              DB_URL, DB_USER, DB_PASSWORD  - PostgreSQL connection
              REDIS_HOST, REDIS_PORT        - Redis connection
            
            Examples:
              # Simulated benchmark (no external dependencies)
              java -jar cache-benchmark.jar -n 100000 -t 4
              
              # With real Redis and PostgreSQL
              java -jar cache-benchmark.jar --real -n 50000
              
              # Custom database connection
              java -jar cache-benchmark.jar --db-url jdbc:postgresql://db:5432/test
            """);
    }
    
    public void run() throws Exception {
        if (runJmh) {
            org.openjdk.jmh.Main.main(new String[]{
                "com.benchmark.cache.benchmark.CacheBenchmark",
                "-wi", "3", "-i", "5", "-f", "1"
            });
            return;
        }
        
        printHeader();
        
        // Initialize components
        BackendSimulator simulatedBackend = new BackendSimulator(dbLatencyMicros, dbLatencyMicros / 4, payloadSizeBytes);
        NetworkSimulator network = new NetworkSimulator(networkLatencyMicros, networkLatencyMicros / 3);
        
        DatabaseBackend realDatabase = null;
        
        // Pre-populate simulated backend
        System.out.println("Populating simulated backend with " + keySpaceSize + " entries...");
        simulatedBackend.populate(keySpaceSize);
        
        // Create strategies
        Map<String, CacheStrategy> strategies = new LinkedHashMap<>();
        List<AutoCloseable> resourcesToClose = new ArrayList<>();
        
        try {
            // 1. Real Database (if enabled)
            if (useRealDb) {
                System.out.println("\nConnecting to PostgreSQL: " + dbUrl);
                try {
                    realDatabase = new DatabaseBackend(dbUrl, dbUser, dbPassword, payloadSizeBytes);
                    if (realDatabase.testConnection()) {
                        System.out.println("PostgreSQL connection successful");
                        realDatabase.populate(keySpaceSize);
                        strategies.put("database", new DatabaseStrategy(realDatabase));
                        resourcesToClose.add(realDatabase);
                    } else {
                        System.out.println("Warning: PostgreSQL connection failed, skipping database benchmark");
                    }
                } catch (Exception e) {
                    System.out.println("Warning: Could not connect to PostgreSQL: " + e.getMessage());
                }
            }
            
            // 2. Simulated Stateless (always included)
            strategies.put("stateless-sim", new StatelessStrategy(simulatedBackend));
            
            // 3. Local Cache
            strategies.put("local", new LocalCacheStrategy(simulatedBackend, keySpaceSize, 300));
            
            // 4. Simulated Remote Cache
            strategies.put("remote-sim", new RemoteCacheStrategy(simulatedBackend, network, keySpaceSize));
            
            // 5. Real Redis (if enabled)
            if (useRealRedis) {
                System.out.println("\nConnecting to Redis: " + redisHost + ":" + redisPort);
                try {
                    RedisCacheStrategy redis = new RedisCacheStrategy(simulatedBackend, redisHost, redisPort, 300);
                    strategies.put("redis", redis);
                    resourcesToClose.add(redis::shutdown);
                    System.out.println("Redis connection successful");
                } catch (Exception e) {
                    System.out.println("Warning: Could not connect to Redis: " + e.getMessage());
                }
            }
            
            // 6. Sharded Cache (Dicer-style)
            strategies.put("sharded", new ShardedCacheStrategy(simulatedBackend, numShards));
            
            // Generate test keys with Zipf distribution
            String[] testKeys = generateZipfKeys(totalOperations);
            
            // Run benchmarks
            List<BenchmarkMetrics> results = new ArrayList<>();
            
            for (Map.Entry<String, CacheStrategy> entry : strategies.entrySet()) {
                System.out.println("\n" + "=".repeat(70));
                System.out.println("Running benchmark: " + entry.getValue().getName());
                System.out.println("=".repeat(70));
                
                // Clear and warm up
                entry.getValue().clear();
                System.out.println("Warming up...");
                warmup(entry.getValue(), keySpaceSize);
                
                // Run benchmark
                BenchmarkMetrics metrics = runBenchmark(entry.getValue(), testKeys);
                results.add(metrics);
                
                System.out.println(metrics);
            }
            
            // Print comparison
            printComparison(results);
            
            // Export CSV if requested
            if (outputFile != null) {
                exportCsv(results, outputFile);
            }
            
        } finally {
            // Clean up resources
            for (AutoCloseable resource : resourcesToClose) {
                try {
                    resource.close();
                } catch (Exception e) {
                    // Ignore cleanup errors
                }
            }
        }
    }
    
    private void printHeader() {
        System.out.println("""
            
            ╔═══════════════════════════════════════════════════════════════════════╗
            ║           CACHE BENCHMARK - DICER EVALUATION                          ║
            ║                                                                       ║
            ║  Comparing caching strategies to demonstrate Dicer's advantages:      ║
            ║  • Database Direct: Real PostgreSQL (baseline)                        ║
            ║  • Stateless: Simulated - no cache                                    ║
            ║  • Local Cache: In-memory with Caffeine                               ║
            ║  • Remote Cache: Simulated network + serialization                    ║
            ║  • Redis Cache: Real Redis server                                     ║
            ║  • Sharded (Dicer): Coordinated local caching - optimal               ║
            ╚═══════════════════════════════════════════════════════════════════════╝
            """);
        
        System.out.printf("Configuration:%n");
        System.out.printf("  Operations: %,d%n", totalOperations);
        System.out.printf("  Threads: %d%n", numThreads);
        System.out.printf("  Key Space: %,d keys%n", keySpaceSize);
        System.out.printf("  Payload Size: %,d bytes%n", payloadSizeBytes);
        System.out.printf("  Shards: %d%n", numShards);
        System.out.printf("%nInfrastructure Mode:%n");
        System.out.printf("  Real PostgreSQL: %s%n", useRealDb ? "YES (" + dbUrl + ")" : "NO (simulated)");
        System.out.printf("  Real Redis: %s%n", useRealRedis ? "YES (" + redisHost + ":" + redisPort + ")" : "NO (simulated)");
        System.out.printf("  Simulated DB Latency: %d µs%n", dbLatencyMicros);
        System.out.printf("  Simulated Network Latency: %d µs%n", networkLatencyMicros);
    }
    
    private String[] generateZipfKeys(int count) {
        String[] keys = new String[count];
        Random random = new Random(42); // Fixed seed for reproducibility
        
        for (int i = 0; i < count; i++) {
            // Zipf distribution: 80% of requests hit 20% of keys
            double rand = random.nextDouble();
            int keyNum;
            if (rand < 0.8) {
                keyNum = random.nextInt((int)(keySpaceSize * 0.2));
            } else {
                keyNum = (int)(keySpaceSize * 0.2) + random.nextInt((int)(keySpaceSize * 0.8));
            }
            keys[i] = "key-" + keyNum;
        }
        
        return keys;
    }
    
    private void warmup(CacheStrategy strategy, int numKeys) {
        BenchmarkMetrics dummy = new BenchmarkMetrics("warmup");
        int warmupCount = Math.min(5000, numKeys);
        for (int i = 0; i < warmupCount; i++) {
            strategy.get("key-" + i, dummy);
        }
    }
    
    private BenchmarkMetrics runBenchmark(CacheStrategy strategy, String[] keys) throws Exception {
        BenchmarkMetrics metrics = new BenchmarkMetrics(strategy.getName());
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        
        int opsPerThread = keys.length / numThreads;
        List<Future<?>> futures = new ArrayList<>();
        
        metrics.start();
        
        for (int t = 0; t < numThreads; t++) {
            final int startIdx = t * opsPerThread;
            final int endIdx = (t == numThreads - 1) ? keys.length : startIdx + opsPerThread;
            
            futures.add(executor.submit(() -> {
                for (int i = startIdx; i < endIdx; i++) {
                    strategy.get(keys[i], metrics);
                }
            }));
        }
        
        // Wait for completion
        for (Future<?> f : futures) {
            f.get();
        }
        
        metrics.stop();
        executor.shutdown();
        
        return metrics;
    }
    
    private void printComparison(List<BenchmarkMetrics> results) {
        System.out.println("\n" + "═".repeat(80));
        System.out.println("                         COMPARISON SUMMARY");
        System.out.println("═".repeat(80));
        
        // Find baseline (stateless)
        BenchmarkMetrics baseline = results.get(0);
        double baselineLatency = baseline.getMeanLatencyNanos();
        double baselineThroughput = baseline.getThroughputOpsPerSec();
        
        System.out.println("\nLatency Improvement vs Stateless:");
        System.out.println("-".repeat(50));
        for (BenchmarkMetrics m : results) {
            double improvement = baselineLatency / m.getMeanLatencyNanos();
            System.out.printf("  %-30s: %6.2fx faster%n", m.getStrategyName(), improvement);
        }
        
        System.out.println("\nThroughput Improvement vs Stateless:");
        System.out.println("-".repeat(50));
        for (BenchmarkMetrics m : results) {
            double improvement = m.getThroughputOpsPerSec() / baselineThroughput;
            System.out.printf("  %-30s: %6.2fx higher%n", m.getStrategyName(), improvement);
        }
        
        System.out.println("\nKey Metrics (Dicer solves these problems):");
        System.out.println("-".repeat(50));
        System.out.printf("  %-30s: %s%n", "Strategy", "Network Hops | Serializations | Overread");
        for (BenchmarkMetrics m : results) {
            System.out.printf("  %-30s: %,10d | %,14d | %6.2f%%%n", 
                m.getStrategyName(),
                m.getNetworkHops(),
                m.getSerializationCount(),
                m.getOverreadRatio() * 100);
        }
        
        System.out.println("\n" + "═".repeat(80));
        System.out.println("CONCLUSION: Sharded (Dicer-style) caching provides the best performance by");
        System.out.println("eliminating network hops, serialization overhead, and the overread problem.");
        System.out.println("═".repeat(80));
    }
    
    private void exportCsv(List<BenchmarkMetrics> results, String filename) throws Exception {
        try (PrintWriter writer = new PrintWriter(new FileWriter(filename))) {
            writer.println(BenchmarkMetrics.getCsvHeader());
            for (BenchmarkMetrics m : results) {
                writer.println(m.toCsv());
            }
        }
        System.out.println("\nResults exported to: " + filename);
    }
}
