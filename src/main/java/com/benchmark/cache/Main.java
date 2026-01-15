package com.benchmark.cache;

import com.benchmark.cache.runner.BenchmarkRunner;
import com.benchmark.cache.runner.BenchmarkServer;

/**
 * Main entry point for the Cache Benchmark application.
 * 
 * Supports two modes:
 * 1. Server mode (default): HTTP API for running benchmarks
 * 2. Runner mode: CLI-based benchmark execution
 * 
 * Usage:
 *   java -jar cache-benchmark.jar server          # Start HTTP server
 *   java -jar cache-benchmark.jar [options]       # Run CLI benchmark
 */
public class Main {
    
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "server".equalsIgnoreCase(args[0])) {
            // Server mode
            BenchmarkServer.main(new String[0]);
        } else {
            // Runner mode (CLI)
            BenchmarkRunner.main(args);
        }
    }
}
