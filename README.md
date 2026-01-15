# Cache Benchmark - Dicer Evaluation

A comprehensive Java benchmarking project for comparing caching strategies, designed to demonstrate why [Databricks' Dicer auto-sharder](https://github.com/databricks/dicer) achieves superior performance.

## Overview

This benchmark compares **six caching strategies** using both simulated and real infrastructure:

| Strategy | Type | Description | Key Insight |
|----------|------|-------------|-------------|
| **Database Direct** | Real | PostgreSQL with no cache | True baseline - actual DB latency |
| **Stateless (Sim)** | Simulated | No cache, simulated backend | Shows "database tax" |
| **Local Cache** | Real | In-memory Caffeine cache | Fast but uncoordinated |
| **Remote Cache (Sim)** | Simulated | Simulated Redis-style | Network + serialization overhead |
| **Redis Cache** | Real | Actual Redis server | Real remote cache overhead |
| **Sharded (Dicer)** | Real | Coordinated local caching | **Best of all worlds** |

### What Problems Does Dicer Solve?

From the [Dicer documentation](https://www.databricks.com/blog/open-sourcing-dicer-databricks-auto-sharder):

1. **Network Latency Tax**: Every request to a remote cache pays network RTT
2. **Serialization Overhead**: CPU cycles wasted on (de)serialization
3. **Overread Problem**: Fetching entire objects when only parts are needed
4. **Cache Inconsistency**: Without coordination, caches can diverge

This benchmark **quantifies these costs** with both simulated and real infrastructure.

---

## Quick Start

### Prerequisites

- Java 17+ (for local builds)
- Maven 3.8+ (optional - Docker can build)
- Docker & Docker Compose
- kubectl (for Kubernetes deployment)
- Local Kubernetes: minikube, kind, or Docker Desktop

---

## Option 1: Docker Compose (Easiest - No Kubernetes)

```bash
cd cache-benchmark-dicer

# Start PostgreSQL and Redis
docker-compose up -d postgres redis

# Wait for services (check they're healthy)
docker-compose ps

# Run the benchmark with real Redis + PostgreSQL
docker-compose up benchmark
```

### Or run the HTTP API server:

```bash
docker-compose up -d benchmark-server

curl http://localhost:8080/health

curl -X POST http://localhost:8080/benchmark/run \
  -H "Content-Type: application/json" \
  -d '{"operations": 100000, "threads": 4}'

curl http://localhost:8080/benchmark/results | jq .
```

### Cleanup:
```bash
docker-compose down -v
```

---

## Option 2: Local Build (No Docker)

### Simulated mode (no external dependencies):
```bash
mvn clean package -DskipTests

java -jar target/cache-benchmark.jar \
  --operations 100000 \
  --threads 4
```

### With real PostgreSQL and Redis:
```bash
# Start backends
docker run -d --name postgres -p 5432:5432 \
  -e POSTGRES_DB=benchmark \
  -e POSTGRES_USER=postgres \
  -e POSTGRES_PASSWORD=postgres \
  postgres:16-alpine

docker run -d --name redis -p 6379:6379 redis:7-alpine

# Run with real infrastructure
java -jar target/cache-benchmark.jar \
  --real \
  --operations 100000
```

---

## Option 3: Kubernetes Deployment

### Step 1: Start Kubernetes

**Minikube:**
```bash
minikube start --cpus=4 --memory=8192
```

**Kind:**
```bash
kind create cluster --name cache-benchmark
```

### Step 2: Build Docker Image

```bash
mvn clean package -DskipTests

# For Minikube:
eval $(minikube docker-env)
docker build -t cache-benchmark:latest .

# For Kind:
docker build -t cache-benchmark:latest .
kind load docker-image cache-benchmark:latest --name cache-benchmark
```

### Step 3: Deploy All Components

```bash
# Create namespace
kubectl apply -f k8s/namespace.yaml

# Deploy PostgreSQL and Redis
kubectl apply -f k8s/postgres.yaml
kubectl apply -f k8s/redis.yaml

# Wait for infrastructure
kubectl wait --for=condition=available deployment/postgres -n cache-benchmark --timeout=120s
kubectl wait --for=condition=available deployment/redis -n cache-benchmark --timeout=60s

# Verify all pods are running
kubectl get pods -n cache-benchmark
```

### Step 4: Run Benchmark

```bash
# Run with real PostgreSQL + Redis
kubectl apply -f k8s/job.yaml
kubectl logs -f job/cache-benchmark-job -n cache-benchmark

# Or run simulated-only (no dependencies)
kubectl delete job cache-benchmark-simulated -n cache-benchmark --ignore-not-found
kubectl logs -f job/cache-benchmark-simulated -n cache-benchmark
```

### Step 5: Deploy HTTP Server (Optional)

```bash
kubectl apply -f k8s/deployment.yaml
kubectl port-forward svc/cache-benchmark 8080:8080 -n cache-benchmark

curl http://localhost:8080/info
```

### Cleanup:
```bash
kubectl delete namespace cache-benchmark
```

---

## Configuration

### CLI Options

```
Basic:
  -n, --operations <num>     Operations count (default: 100000)
  -t, --threads <num>        Thread count (default: 4)
  -k, --keys <num>           Key space size (default: 10000)
  -p, --payload <bytes>      Payload size (default: 1024)
  -s, --shards <num>         Shard count (default: 4)

Infrastructure:
  --real                     Use real PostgreSQL + Redis
  --real-db                  Use real PostgreSQL only
  --real-redis               Use real Redis only
  --db-url <url>             PostgreSQL JDBC URL
  --redis-host <host>        Redis hostname

Simulation:
  --db-latency <µs>          Simulated DB latency (default: 500)
  --network-latency <µs>     Simulated network latency (default: 150)
```

### Environment Variables

```bash
DB_URL=jdbc:postgresql://localhost:5432/benchmark
DB_USER=postgres
DB_PASSWORD=postgres
REDIS_HOST=localhost
REDIS_PORT=6379
```

---

## Understanding Results

### Sample Output

```
╔══════════════════════════════════════════════════════════════════╗
║  BENCHMARK RESULTS: SHARDED CACHE (Dicer-style)                  ║
╠══════════════════════════════════════════════════════════════════╣
║  LATENCY (microseconds)                                          ║
║    P50:         0.15 µs    P95:         0.28 µs                  ║
║    P99:         0.45 µs    P99.9:       1.20 µs                  ║
╠══════════════════════════════════════════════════════════════════╣
║  OVERHEAD (problems Dicer solves)                                ║
║    Network Hops:            0    Serializations:          0      ║
╚══════════════════════════════════════════════════════════════════╝
```

### Expected Results

| Strategy | Latency | Network Hops | Serializations |
|----------|---------|--------------|----------------|
| Database Direct | Baseline | 0 | 0 |
| Local Cache | **~100x faster** | 0 | 0 |
| Redis (Real) | ~5-10x faster | **High** | **High** |
| **Sharded (Dicer)** | **~100x faster** | **0** | **0** |

**Key insight**: Sharded achieves local cache speed with coordination!

---

## References

- [Dicer GitHub](https://github.com/databricks/dicer)
- [Dicer Blog Post](https://www.databricks.com/blog/open-sourcing-dicer-databricks-auto-sharder)
- [Slicer Paper (OSDI 2016)](https://www.usenix.org/system/files/conference/osdi16/osdi16-adya.pdf)

## License

Apache 2.0
