package com.benchmark.cache.runner;

import com.benchmark.cache.metrics.BenchmarkMetrics;
import com.benchmark.cache.simulator.BackendSimulator;
import com.benchmark.cache.simulator.NetworkSimulator;
import com.benchmark.cache.strategy.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;

import java.io.*;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;

/**
 * HTTP Server for running cache benchmarks in Kubernetes.
 * 
 * Endpoints:
 *   GET  /health           - Health check for K8s probes
 *   GET  /ready            - Readiness check
 *   POST /benchmark/run    - Run benchmark with config
 *   GET  /benchmark/status - Get current benchmark status
 *   GET  /metrics          - Prometheus-format metrics
 * 
 * This allows running benchmarks as a Kubernetes Job or Deployment
 * and collecting results via HTTP.
 */
public class BenchmarkServer {
    
    private final int port;
    private final ObjectMapper objectMapper;
    private HttpServer server;
    
    // Benchmark state
    private volatile boolean benchmarkRunning = false;
    private volatile BenchmarkResult lastResult = null;
    private final Map<String, BenchmarkMetrics> currentMetrics = new ConcurrentHashMap<>();
    
    // Pod identity for sharding
    private final String podName;
    private final int podIndex;
    private final int totalPods;
    
    public BenchmarkServer(int port) {
        this.port = port;
        this.objectMapper = new ObjectMapper();
        
        // Get pod identity from environment (set by K8s)
        this.podName = System.getenv().getOrDefault("POD_NAME", "benchmark-0");
        this.podIndex = extractPodIndex(podName);
        this.totalPods = Integer.parseInt(System.getenv().getOrDefault("TOTAL_PODS", "1"));
    }
    
    private int extractPodIndex(String name) {
        try {
            String[] parts = name.split("-");
            return Integer.parseInt(parts[parts.length - 1]);
        } catch (Exception e) {
            return 0;
        }
    }
    
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        
        // Health endpoints
        server.createContext("/health", this::handleHealth);
        server.createContext("/ready", this::handleReady);
        
        // Benchmark endpoints
        server.createContext("/benchmark/run", this::handleRunBenchmark);
        server.createContext("/benchmark/status", this::handleStatus);
        server.createContext("/benchmark/results", this::handleResults);
        
        // Metrics endpoint
        server.createContext("/metrics", this::handleMetrics);
        
        // Info endpoint
        server.createContext("/info", this::handleInfo);
        
        server.setExecutor(Executors.newFixedThreadPool(10));
        server.start();
        
        System.out.println("Benchmark server started on port " + port);
        System.out.println("Pod: " + podName + " (index: " + podIndex + "/" + totalPods + ")");
    }
    
    public void stop() {
        if (server != null) {
            server.stop(5);
        }
    }
    
    // ==================== Health Endpoints ====================
    
    private void handleHealth(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, Map.of("status", "healthy", "pod", podName));
    }
    
    private void handleReady(HttpExchange exchange) throws IOException {
        if (benchmarkRunning) {
            sendJson(exchange, 503, Map.of("status", "busy", "message", "Benchmark in progress"));
        } else {
            sendJson(exchange, 200, Map.of("status", "ready"));
        }
    }
    
    // ==================== Benchmark Endpoints ====================
    
    private void handleRunBenchmark(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, Map.of("error", "Method not allowed"));
            return;
        }
        
        if (benchmarkRunning) {
            sendJson(exchange, 409, Map.of("error", "Benchmark already running"));
            return;
        }
        
        // Parse config from request body
        BenchmarkConfig config;
        try {
            config = objectMapper.readValue(exchange.getRequestBody(), BenchmarkConfig.class);
        } catch (Exception e) {
            config = new BenchmarkConfig(); // Use defaults
        }
        
        // Run benchmark asynchronously
        final BenchmarkConfig finalConfig = config;
        CompletableFuture.runAsync(() -> runBenchmark(finalConfig));
        
        sendJson(exchange, 202, Map.of(
            "status", "started",
            "config", config,
            "pod", podName
        ));
    }
    
    private void handleStatus(HttpExchange exchange) throws IOException {
        Map<String, Object> status = new HashMap<>();
        status.put("running", benchmarkRunning);
        status.put("pod", podName);
        
        if (!currentMetrics.isEmpty()) {
            Map<String, Object> progress = new HashMap<>();
            for (var entry : currentMetrics.entrySet()) {
                progress.put(entry.getKey(), Map.of(
                    "operations", entry.getValue().getTotalOperations(),
                    "hitRate", entry.getValue().getCacheHitRate()
                ));
            }
            status.put("progress", progress);
        }
        
        sendJson(exchange, 200, status);
    }
    
    private void handleResults(HttpExchange exchange) throws IOException {
        if (lastResult == null) {
            sendJson(exchange, 404, Map.of("error", "No results available"));
            return;
        }
        sendJson(exchange, 200, lastResult);
    }
    
    // ==================== Metrics Endpoint ====================
    
    private void handleMetrics(HttpExchange exchange) throws IOException {
        StringBuilder sb = new StringBuilder();
        
        // Prometheus format metrics
        sb.append("# HELP benchmark_running Whether a benchmark is currently running\n");
        sb.append("# TYPE benchmark_running gauge\n");
        sb.append("benchmark_running{pod=\"").append(podName).append("\"} ")
          .append(benchmarkRunning ? 1 : 0).append("\n");
        
        if (lastResult != null) {
            for (var entry : lastResult.metrics.entrySet()) {
                String strategy = entry.getKey().toLowerCase().replaceAll("[^a-z0-9]", "_");
                var m = entry.getValue();
                
                sb.append("# HELP cache_latency_p99_us P99 latency in microseconds\n");
                sb.append("cache_latency_p99_us{strategy=\"").append(strategy)
                  .append("\",pod=\"").append(podName).append("\"} ")
                  .append(m.p99LatencyUs).append("\n");
                
                sb.append("# HELP cache_throughput_ops Throughput in ops/sec\n");
                sb.append("cache_throughput_ops{strategy=\"").append(strategy)
                  .append("\",pod=\"").append(podName).append("\"} ")
                  .append(m.throughputOps).append("\n");
                
                sb.append("# HELP cache_hit_rate Cache hit rate (0-1)\n");
                sb.append("cache_hit_rate{strategy=\"").append(strategy)
                  .append("\",pod=\"").append(podName).append("\"} ")
                  .append(m.hitRate).append("\n");
            }
        }
        
        byte[] response = sb.toString().getBytes();
        exchange.getResponseHeaders().set("Content-Type", "text/plain");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    // ==================== Info Endpoint ====================
    
    private void handleInfo(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, Map.of(
            "name", "Cache Benchmark - Dicer Evaluation",
            "version", "1.0.0",
            "pod", podName,
            "podIndex", podIndex,
            "totalPods", totalPods,
            "endpoints", List.of(
                "GET /health - Health check",
                "GET /ready - Readiness check",
                "POST /benchmark/run - Start benchmark",
                "GET /benchmark/status - Check status",
                "GET /benchmark/results - Get results",
                "GET /metrics - Prometheus metrics"
            )
        ));
    }
    
    // ==================== Benchmark Execution ====================
    
    private void runBenchmark(BenchmarkConfig config) {
        benchmarkRunning = true;
        currentMetrics.clear();
        
        try {
            System.out.println("Starting benchmark with config: " + config);
            
            // Initialize
            BackendSimulator backend = new BackendSimulator(
                config.dbLatencyMicros, config.dbLatencyMicros / 4, config.payloadSizeBytes);
            NetworkSimulator network = new NetworkSimulator(
                config.networkLatencyMicros, config.networkLatencyMicros / 3);
            
            backend.populate(config.keySpaceSize);
            
            // Create strategies
            Map<String, CacheStrategy> strategies = new LinkedHashMap<>();
            strategies.put("stateless", new StatelessStrategy(backend));
            strategies.put("local", new LocalCacheStrategy(backend, config.keySpaceSize, 300));
            strategies.put("remote", new RemoteCacheStrategy(backend, network, config.keySpaceSize));
            strategies.put("sharded", new ShardedCacheStrategy(backend, config.numShards));
            
            // Generate keys
            String[] keys = generateKeys(config.operations, config.keySpaceSize);
            
            // Run each strategy
            Map<String, MetricsSummary> results = new LinkedHashMap<>();
            
            for (var entry : strategies.entrySet()) {
                String name = entry.getKey();
                CacheStrategy strategy = entry.getValue();
                
                System.out.println("Running: " + strategy.getName());
                
                // Warmup
                BenchmarkMetrics warmupMetrics = new BenchmarkMetrics("warmup");
                for (int i = 0; i < Math.min(5000, config.keySpaceSize); i++) {
                    strategy.get("key-" + i, warmupMetrics);
                }
                
                // Run
                BenchmarkMetrics metrics = new BenchmarkMetrics(strategy.getName());
                currentMetrics.put(name, metrics);
                
                metrics.start();
                ExecutorService executor = Executors.newFixedThreadPool(config.threads);
                int opsPerThread = keys.length / config.threads;
                List<Future<?>> futures = new ArrayList<>();
                
                for (int t = 0; t < config.threads; t++) {
                    final int start = t * opsPerThread;
                    final int end = (t == config.threads - 1) ? keys.length : start + opsPerThread;
                    
                    futures.add(executor.submit(() -> {
                        for (int i = start; i < end; i++) {
                            strategy.get(keys[i], metrics);
                        }
                    }));
                }
                
                for (Future<?> f : futures) {
                    f.get();
                }
                metrics.stop();
                executor.shutdown();
                
                // Store results
                results.put(name, new MetricsSummary(metrics));
                System.out.println(metrics);
            }
            
            lastResult = new BenchmarkResult(config, results, podName);
            System.out.println("Benchmark completed successfully");
            
        } catch (Exception e) {
            System.err.println("Benchmark failed: " + e.getMessage());
            e.printStackTrace();
        } finally {
            benchmarkRunning = false;
        }
    }
    
    private String[] generateKeys(int count, int keySpace) {
        String[] keys = new String[count];
        Random random = new Random(42);
        for (int i = 0; i < count; i++) {
            double r = random.nextDouble();
            int keyNum = r < 0.8 
                ? random.nextInt((int)(keySpace * 0.2))
                : (int)(keySpace * 0.2) + random.nextInt((int)(keySpace * 0.8));
            keys[i] = "key-" + keyNum;
        }
        return keys;
    }
    
    private void sendJson(HttpExchange exchange, int code, Object data) throws IOException {
        byte[] response = objectMapper.writeValueAsBytes(data);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    // ==================== Data Classes ====================
    
    public static class BenchmarkConfig {
        public int operations = 100000;
        public int threads = 4;
        public int keySpaceSize = 10000;
        public int payloadSizeBytes = 1024;
        public int numShards = 4;
        public long dbLatencyMicros = 500;
        public long networkLatencyMicros = 150;
        
        @Override
        public String toString() {
            return String.format("ops=%d, threads=%d, keys=%d, payload=%d, shards=%d",
                operations, threads, keySpaceSize, payloadSizeBytes, numShards);
        }
    }
    
    public static class MetricsSummary {
        public long totalOps;
        public double throughputOps;
        public double p50LatencyUs;
        public double p95LatencyUs;
        public double p99LatencyUs;
        public double meanLatencyUs;
        public double hitRate;
        public long networkHops;
        public long serializations;
        
        public MetricsSummary() {}
        
        public MetricsSummary(BenchmarkMetrics m) {
            this.totalOps = m.getTotalOperations();
            this.throughputOps = m.getThroughputOpsPerSec();
            this.p50LatencyUs = m.getP50LatencyNanos() / 1000.0;
            this.p95LatencyUs = m.getP95LatencyNanos() / 1000.0;
            this.p99LatencyUs = m.getP99LatencyNanos() / 1000.0;
            this.meanLatencyUs = m.getMeanLatencyNanos() / 1000.0;
            this.hitRate = m.getCacheHitRate();
            this.networkHops = m.getNetworkHops();
            this.serializations = m.getSerializationCount();
        }
    }
    
    public static class BenchmarkResult {
        public BenchmarkConfig config;
        public Map<String, MetricsSummary> metrics;
        public String pod;
        public long timestamp;
        
        public BenchmarkResult() {}
        
        public BenchmarkResult(BenchmarkConfig config, Map<String, MetricsSummary> metrics, String pod) {
            this.config = config;
            this.metrics = metrics;
            this.pod = pod;
            this.timestamp = System.currentTimeMillis();
        }
    }
    
    // ==================== Main ====================
    
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        
        BenchmarkServer server = new BenchmarkServer(port);
        server.start();
        
        // Keep running
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        Thread.currentThread().join();
    }
}
