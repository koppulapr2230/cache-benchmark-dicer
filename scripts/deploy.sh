#!/bin/bash
#
# Build and Deploy Cache Benchmark to Local Kubernetes
#
# Usage:
#   ./scripts/deploy.sh [build|deploy|all|clean]
#
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
IMAGE_NAME="cache-benchmark"
IMAGE_TAG="latest"
NAMESPACE="cache-benchmark"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

log_info() {
    echo -e "${GREEN}[INFO]${NC} $1"
}

log_warn() {
    echo -e "${YELLOW}[WARN]${NC} $1"
}

log_error() {
    echo -e "${RED}[ERROR]${NC} $1"
}

check_prerequisites() {
    log_info "Checking prerequisites..."
    
    if ! command -v docker &> /dev/null; then
        log_error "Docker is not installed"
        exit 1
    fi
    
    if ! command -v kubectl &> /dev/null; then
        log_error "kubectl is not installed"
        exit 1
    fi
    
    # Check if kubernetes cluster is running
    if ! kubectl cluster-info &> /dev/null; then
        log_error "Cannot connect to Kubernetes cluster"
        log_info "Please ensure your local K8s cluster is running (minikube, kind, docker-desktop)"
        exit 1
    fi
    
    log_info "All prerequisites met"
}

build_maven() {
    log_info "Building Maven project..."
    cd "$PROJECT_DIR"
    
    if command -v mvn &> /dev/null; then
        mvn clean package -DskipTests -B
    else
        log_info "Maven not found locally, will build in Docker"
    fi
}

build_docker() {
    log_info "Building Docker image: ${IMAGE_NAME}:${IMAGE_TAG}"
    cd "$PROJECT_DIR"
    
    # Check if using minikube
    if command -v minikube &> /dev/null && minikube status &> /dev/null; then
        log_info "Detected minikube, configuring Docker environment..."
        eval $(minikube docker-env)
    fi
    
    # Check if using kind
    if command -v kind &> /dev/null; then
        docker build -t "${IMAGE_NAME}:${IMAGE_TAG}" .
        
        # Load image into kind cluster
        CLUSTER_NAME=$(kind get clusters 2>/dev/null | head -1)
        if [ -n "$CLUSTER_NAME" ]; then
            log_info "Loading image into kind cluster: $CLUSTER_NAME"
            kind load docker-image "${IMAGE_NAME}:${IMAGE_TAG}" --name "$CLUSTER_NAME"
        fi
    else
        docker build -t "${IMAGE_NAME}:${IMAGE_TAG}" .
    fi
    
    log_info "Docker image built successfully"
}

deploy_k8s() {
    log_info "Deploying to Kubernetes..."
    cd "$PROJECT_DIR"
    
    # Create namespace if it doesn't exist
    kubectl create namespace "$NAMESPACE" --dry-run=client -o yaml | kubectl apply -f -
    
    # Deploy infrastructure first
    log_info "Deploying PostgreSQL..."
    kubectl apply -f k8s/postgres.yaml
    
    log_info "Deploying Redis..."
    kubectl apply -f k8s/redis.yaml
    
    # Wait for infrastructure to be ready
    log_info "Waiting for PostgreSQL to be ready..."
    kubectl wait --for=condition=available --timeout=120s deployment/postgres -n "$NAMESPACE" || true
    
    log_info "Waiting for Redis to be ready..."
    kubectl wait --for=condition=available --timeout=60s deployment/redis -n "$NAMESPACE" || true
    
    # Apply benchmark manifests
    kubectl apply -f k8s/configmap.yaml
    kubectl apply -f k8s/deployment.yaml
    
    log_info "Waiting for benchmark pods to be ready..."
    kubectl wait --for=condition=available --timeout=120s deployment/cache-benchmark -n "$NAMESPACE" || true
    
    log_info "Deployment successful!"
    kubectl get pods -n "$NAMESPACE"
}

run_job() {
    log_info "Running benchmark job..."
    cd "$PROJECT_DIR"
    
    # Delete existing job if present
    kubectl delete job cache-benchmark-job -n "$NAMESPACE" --ignore-not-found
    
    # Create the job
    kubectl apply -f k8s/job.yaml
    
    log_info "Job started. Watching logs..."
    sleep 5
    
    # Stream logs
    kubectl logs -f job/cache-benchmark-job -n "$NAMESPACE" || true
    
    # Check job status
    kubectl get job cache-benchmark-job -n "$NAMESPACE"
}

clean() {
    log_info "Cleaning up..."
    
    kubectl delete namespace "$NAMESPACE" --ignore-not-found
    
    log_info "Cleanup complete"
}

show_status() {
    log_info "Current status:"
    echo ""
    kubectl get all -n "$NAMESPACE" 2>/dev/null || log_warn "Namespace not found"
    echo ""
    
    # Get service URL
    NODE_PORT=$(kubectl get service cache-benchmark-external -n "$NAMESPACE" -o jsonpath='{.spec.ports[0].nodePort}' 2>/dev/null || echo "")
    if [ -n "$NODE_PORT" ]; then
        log_info "Service available at: http://localhost:${NODE_PORT}"
        log_info "Try: curl http://localhost:${NODE_PORT}/info"
    fi
}

print_usage() {
    echo "Usage: $0 [command]"
    echo ""
    echo "Commands:"
    echo "  build     Build Maven project and Docker image"
    echo "  deploy    Deploy to Kubernetes cluster"
    echo "  all       Build and deploy"
    echo "  job       Run benchmark as a Kubernetes Job"
    echo "  status    Show deployment status"
    echo "  clean     Remove all resources"
    echo "  help      Show this help message"
    echo ""
    echo "Example workflow:"
    echo "  $0 all      # Build and deploy"
    echo "  $0 job      # Run benchmark"
    echo "  $0 status   # Check status"
}

# Main
case "${1:-help}" in
    build)
        check_prerequisites
        build_maven
        build_docker
        ;;
    deploy)
        check_prerequisites
        deploy_k8s
        show_status
        ;;
    all)
        check_prerequisites
        build_maven
        build_docker
        deploy_k8s
        show_status
        ;;
    job)
        check_prerequisites
        run_job
        ;;
    status)
        show_status
        ;;
    clean)
        clean
        ;;
    help|*)
        print_usage
        ;;
esac
