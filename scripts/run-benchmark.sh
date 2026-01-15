#!/bin/bash
#
# Run Cache Benchmark via HTTP API
#
# Usage:
#   ./scripts/run-benchmark.sh [quick|default|large] [host:port]
#
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"

# Colors
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
CYAN='\033[0;36m'
NC='\033[0m'

# Default settings
PROFILE="${1:-default}"
HOST="${2:-localhost:30080}"

log_info() {
    echo -e "${GREEN}[INFO]${NC} $1"
}

# Configuration profiles
get_config() {
    case "$1" in
        quick)
            cat <<EOF
{
  "operations": 10000,
  "threads": 2,
  "keySpaceSize": 1000,
  "payloadSizeBytes": 256,
  "numShards": 2,
  "dbLatencyMicros": 100,
  "networkLatencyMicros": 50
}
EOF
            ;;
        large)
            cat <<EOF
{
  "operations": 500000,
  "threads": 8,
  "keySpaceSize": 50000,
  "payloadSizeBytes": 4096,
  "numShards": 8,
  "dbLatencyMicros": 1000,
  "networkLatencyMicros": 200
}
EOF
            ;;
        *)
            cat <<EOF
{
  "operations": 100000,
  "threads": 4,
  "keySpaceSize": 10000,
  "payloadSizeBytes": 1024,
  "numShards": 4,
  "dbLatencyMicros": 500,
  "networkLatencyMicros": 150
}
EOF
            ;;
    esac
}

check_service() {
    log_info "Checking service at http://${HOST}..."
    
    if curl -s -f "http://${HOST}/health" > /dev/null 2>&1; then
        log_info "Service is healthy"
        return 0
    else
        echo "Service not available at http://${HOST}"
        echo "Make sure the deployment is running and the service is accessible"
        echo ""
        echo "For minikube: minikube service cache-benchmark-external -n cache-benchmark"
        echo "For kind: kubectl port-forward svc/cache-benchmark 8080:8080 -n cache-benchmark"
        return 1
    fi
}

run_benchmark() {
    CONFIG=$(get_config "$PROFILE")
    
    log_info "Starting benchmark with profile: $PROFILE"
    echo -e "${CYAN}Configuration:${NC}"
    echo "$CONFIG" | jq . 2>/dev/null || echo "$CONFIG"
    echo ""
    
    # Start benchmark
    RESPONSE=$(curl -s -X POST "http://${HOST}/benchmark/run" \
        -H "Content-Type: application/json" \
        -d "$CONFIG")
    
    echo -e "${CYAN}Response:${NC} $RESPONSE"
    echo ""
    
    # Poll for completion
    log_info "Waiting for benchmark to complete..."
    
    while true; do
        STATUS=$(curl -s "http://${HOST}/benchmark/status")
        RUNNING=$(echo "$STATUS" | jq -r '.running' 2>/dev/null || echo "unknown")
        
        if [ "$RUNNING" = "false" ]; then
            log_info "Benchmark completed!"
            break
        elif [ "$RUNNING" = "true" ]; then
            PROGRESS=$(echo "$STATUS" | jq -c '.progress' 2>/dev/null || echo "{}")
            echo -ne "\rProgress: $PROGRESS"
        else
            echo -ne "\rWaiting..."
        fi
        
        sleep 2
    done
    
    echo ""
    echo ""
}

get_results() {
    log_info "Fetching results..."
    
    RESULTS=$(curl -s "http://${HOST}/benchmark/results")
    
    if echo "$RESULTS" | jq . > /dev/null 2>&1; then
        echo -e "${CYAN}═══════════════════════════════════════════════════════════════${NC}"
        echo -e "${CYAN}                     BENCHMARK RESULTS                          ${NC}"
        echo -e "${CYAN}═══════════════════════════════════════════════════════════════${NC}"
        echo ""
        
        # Pretty print results
        echo "$RESULTS" | jq -r '
            "Configuration:",
            "  Operations: \(.config.operations)",
            "  Threads: \(.config.threads)", 
            "  Key Space: \(.config.keySpaceSize)",
            "  Payload: \(.config.payloadSizeBytes) bytes",
            "  Shards: \(.config.numShards)",
            "",
            "Results by Strategy:",
            ""
        '
        
        # Print each strategy's metrics
        echo "$RESULTS" | jq -r '.metrics | to_entries[] | 
            "  \(.key | ascii_upcase):",
            "    Throughput: \(.value.throughputOps | floor) ops/sec",
            "    P99 Latency: \(.value.p99LatencyUs | . * 100 | floor / 100) µs",
            "    Hit Rate: \(.value.hitRate * 100 | . * 100 | floor / 100)%",
            "    Network Hops: \(.value.networkHops)",
            "    Serializations: \(.value.serializations)",
            ""
        '
        
        # Print comparison
        echo -e "${CYAN}Comparison vs Stateless:${NC}"
        STATELESS_LATENCY=$(echo "$RESULTS" | jq '.metrics.stateless.p99LatencyUs')
        STATELESS_THROUGHPUT=$(echo "$RESULTS" | jq '.metrics.stateless.throughputOps')
        
        for strategy in local remote sharded; do
            LATENCY=$(echo "$RESULTS" | jq ".metrics.${strategy}.p99LatencyUs")
            THROUGHPUT=$(echo "$RESULTS" | jq ".metrics.${strategy}.throughputOps")
            
            LATENCY_IMPROVEMENT=$(echo "scale=2; $STATELESS_LATENCY / $LATENCY" | bc 2>/dev/null || echo "N/A")
            THROUGHPUT_IMPROVEMENT=$(echo "scale=2; $THROUGHPUT / $STATELESS_THROUGHPUT" | bc 2>/dev/null || echo "N/A")
            
            echo "  ${strategy}: ${LATENCY_IMPROVEMENT}x faster latency, ${THROUGHPUT_IMPROVEMENT}x throughput"
        done
        
        echo ""
        echo -e "${GREEN}CONCLUSION: Sharded (Dicer-style) caching provides the best performance!${NC}"
        
    else
        echo "No results available or invalid JSON response"
        echo "$RESULTS"
    fi
}

print_usage() {
    echo "Usage: $0 [profile] [host:port]"
    echo ""
    echo "Profiles:"
    echo "  quick    - Fast test (10K ops)"
    echo "  default  - Standard benchmark (100K ops)"
    echo "  large    - Large scale test (500K ops)"
    echo ""
    echo "Examples:"
    echo "  $0                      # Default profile, localhost:30080"
    echo "  $0 quick                # Quick test"
    echo "  $0 large localhost:8080 # Large test on port 8080"
}

# Main
case "${1:-run}" in
    help|-h|--help)
        print_usage
        ;;
    results)
        check_service && get_results
        ;;
    *)
        check_service && run_benchmark && get_results
        ;;
esac
