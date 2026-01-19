#!/bin/bash
#
# One-Click Deployment Script for Temperature Proxy API
#
# Usage:
#   ./scripts/deploy.sh [options]
#
# Options:
#   --mode docker|k8s   Deployment mode (default: auto-detect)
#   --no-monitoring     Skip monitoring stack deployment
#   --force             Skip confirmation prompts
#   --help              Show this help
#
# Examples:
#   ./scripts/deploy.sh                    # Auto-detect best mode
#   ./scripts/deploy.sh --mode docker      # Force Docker Compose
#   ./scripts/deploy.sh --mode k8s         # Force Kubernetes
#

set -euo pipefail

# Colors
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m'

# Configuration
MODE=""
NO_MONITORING=false
FORCE=false
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

# Parse arguments
while [[ $# -gt 0 ]]; do
    case $1 in
        --mode)
            MODE="$2"
            shift 2
            ;;
        --no-monitoring)
            NO_MONITORING=true
            shift
            ;;
        --force)
            FORCE=true
            shift
            ;;
        -h|--help)
            head -20 "$0" | tail -18
            exit 0
            ;;
        *)
            echo -e "${RED}Unknown option: $1${NC}"
            exit 1
            ;;
    esac
done

# Logging functions
log_info() { echo -e "${BLUE}[INFO]${NC} $1"; }
log_success() { echo -e "${GREEN}[OK]${NC} $1"; }
log_warning() { echo -e "${YELLOW}[WARN]${NC} $1"; }
log_error() { echo -e "${RED}[ERROR]${NC} $1"; }
log_step() {
    echo ""
    echo -e "${CYAN}════════════════════════════════════════════════════════════${NC}"
    echo -e "${CYAN}  $1${NC}"
    echo -e "${CYAN}════════════════════════════════════════════════════════════${NC}"
    echo ""
}

# Check if Docker is running
check_docker() {
    if ! docker info &>/dev/null; then
        return 1
    fi
    return 0
}

# Check if Loki Docker driver is installed
check_loki_driver() {
    if docker plugin ls 2>/dev/null | grep -q "loki.*true"; then
        return 0
    fi
    return 1
}

# Install Loki Docker driver
install_loki_driver() {
    log_info "Installing Loki Docker driver..."
    if docker plugin install grafana/loki-docker-driver:latest --alias loki --grant-all-permissions; then
        log_success "Loki Docker driver installed"
        return 0
    else
        log_error "Failed to install Loki Docker driver"
        return 1
    fi
}

# Check if k3d is available
check_k3d() {
    if command -v k3d &>/dev/null; then
        return 0
    fi
    return 1
}

# Check if kubectl is available
check_kubectl() {
    if command -v kubectl &>/dev/null; then
        return 0
    fi
    return 1
}

# Check if k6 is available
check_k6() {
    if command -v k6 &>/dev/null; then
        return 0
    fi
    return 1
}

# Detect best deployment mode
detect_mode() {
    log_info "Auto-detecting deployment mode..."
    
    if ! check_docker; then
        log_error "Docker is not running. Please start Docker first."
        echo ""
        echo "  macOS:  open -a Docker"
        echo "  Linux:  sudo systemctl start docker"
        exit 1
    fi
    
    if check_k3d && check_kubectl; then
        log_info "k3d and kubectl found - Kubernetes mode available"
        echo -e "  ${GREEN}[OK]${NC} Docker running"
        echo -e "  ${GREEN}[OK]${NC} k3d available"
        echo -e "  ${GREEN}[OK]${NC} kubectl available"
        
        if [ "$FORCE" = false ]; then
            echo ""
            echo "Which deployment mode would you like to use?"
            echo "  1) Docker Compose (simpler, faster startup)"
            echo "  2) Kubernetes (k3d) (full K8s features, HPA, etc.)"
            echo ""
            read -p "Enter choice [1/2] (default: 1): " choice
            case $choice in
                2) MODE="k8s" ;;
                *) MODE="docker" ;;
            esac
        else
            MODE="docker"
        fi
    else
        log_info "k3d or kubectl not found - using Docker Compose mode"
        MODE="docker"
    fi
    
    log_success "Selected mode: $MODE"
}

# Deploy with Docker Compose
deploy_docker() {
    log_step "Deploying with Docker Compose"
    
    cd "$PROJECT_DIR"
    
    # Check for Loki driver
    if check_loki_driver; then
        log_success "Loki Docker driver is installed"
        COMPOSE_FILE="docker-compose.local.yml"
    else
        log_warning "Loki Docker driver not found"
        echo ""
        echo "The Loki driver enables log aggregation in Grafana."
        echo "Without it, logs will only be available via 'docker logs'."
        echo ""
        
        if [ "$FORCE" = false ]; then
            read -p "Install Loki driver now? [y/N]: " install_choice
            if [[ "$install_choice" =~ ^[Yy]$ ]]; then
                if install_loki_driver; then
                    COMPOSE_FILE="docker-compose.local.yml"
                else
                    log_warning "Falling back to simple mode without Loki"
                    COMPOSE_FILE="docker-compose.simple.yml"
                fi
            else
                COMPOSE_FILE="docker-compose.simple.yml"
            fi
        else
            COMPOSE_FILE="docker-compose.simple.yml"
        fi
    fi
    
    log_info "Using compose file: $COMPOSE_FILE"
    
    # Check if compose file exists
    if [ ! -f "$COMPOSE_FILE" ]; then
        log_error "Compose file not found: $COMPOSE_FILE"
        exit 1
    fi
    
    # Stop existing containers
    log_info "Stopping any existing containers..."
    docker-compose -f "$COMPOSE_FILE" down 2>/dev/null || true
    
    # Start services
    log_info "Building and starting services..."
    docker-compose -f "$COMPOSE_FILE" up -d --build
    
    # Wait for services
    log_info "Waiting for services to be ready..."
    sleep 10
    
    # Health check
    local retries=30
    while [ $retries -gt 0 ]; do
        if curl -sf http://localhost:8080/actuator/health &>/dev/null; then
            break
        fi
        echo -n "."
        sleep 2
        retries=$((retries - 1))
    done
    echo ""
    
    if [ $retries -eq 0 ]; then
        log_error "Application failed to start"
        echo ""
        echo "Check logs with: docker-compose -f $COMPOSE_FILE logs app"
        exit 1
    fi
    
    log_success "Docker Compose deployment complete!"
    print_docker_urls "$COMPOSE_FILE"
}

# Deploy to Kubernetes
deploy_k8s() {
    log_step "Deploying to Kubernetes (k3d)"
    
    cd "$PROJECT_DIR"
    
    local CLUSTER_NAME="temp-proxy-api"
    local K8S_CONTEXT="k3d-${CLUSTER_NAME}"
    
    # Create cluster if not exists
    if ! k3d cluster list 2>/dev/null | grep -q "$CLUSTER_NAME"; then
        log_info "Creating k3d cluster..."
        k3d cluster create "$CLUSTER_NAME" \
            --port "8080:80@loadbalancer" \
            --port "9090:9090@loadbalancer" \
            --port "3000:3000@loadbalancer" \
            --agents 2 \
            --wait
    else
        log_info "Cluster $CLUSTER_NAME already exists"
    fi
    
    kubectl config use-context "$K8S_CONTEXT"
    log_success "Connected to cluster: $CLUSTER_NAME"
    
    # Install NGINX Ingress
    log_info "Installing NGINX Ingress Controller..."
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/ingress-nginx/main/deploy/static/provider/cloud/deploy.yaml 2>/dev/null || true
    kubectl wait --namespace ingress-nginx --for=condition=ready pod --selector=app.kubernetes.io/component=controller --timeout=120s 2>/dev/null || true
    
    # Install metrics-server
    log_info "Installing metrics-server for HPA..."
    kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml 2>/dev/null || true
    kubectl patch deployment metrics-server -n kube-system --type='json' \
        -p='[{"op": "add", "path": "/spec/template/spec/containers/0/args/-", "value": "--kubelet-insecure-tls"}]' 2>/dev/null || true
    kubectl rollout status deployment/metrics-server -n kube-system --timeout=120s 2>/dev/null || true
    
    # Install kube-state-metrics
    log_info "Installing kube-state-metrics..."
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/cluster-role.yaml 2>/dev/null || true
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/cluster-role-binding.yaml 2>/dev/null || true
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/service-account.yaml 2>/dev/null || true
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/deployment.yaml 2>/dev/null || true
    kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/service.yaml 2>/dev/null || true
    
    # Build and import Docker image
    log_info "Building Docker image..."
    docker build -t temp-proxy-api:latest "$PROJECT_DIR"
    
    log_info "Importing image to k3d cluster..."
    k3d image import temp-proxy-api:latest -c "$CLUSTER_NAME"
    
    # Deploy application
    log_info "Deploying application..."
    kubectl apply -k k8s/
    kubectl rollout status deployment/temp-proxy-api --timeout=120s
    
    # Deploy monitoring if not skipped
    if [ "$NO_MONITORING" = false ]; then
        log_info "Deploying monitoring stack..."
        kubectl apply -f k8s/monitoring.yaml
        
        # Create dashboard ConfigMap
        kubectl delete configmap grafana-dashboard -n monitoring 2>/dev/null || true
        kubectl create configmap grafana-dashboard \
            --from-file=infra/grafana/dashboards/temp-proxy-api.json \
            -n monitoring
        
        kubectl rollout status deployment/prometheus -n monitoring --timeout=120s 2>/dev/null || true
        kubectl rollout status deployment/grafana -n monitoring --timeout=120s 2>/dev/null || true
    fi
    
    log_success "Kubernetes deployment complete!"
    
    # Setup port-forwarding
    setup_port_forwards
    
    print_k8s_urls
}

# Setup port forwards
setup_port_forwards() {
    log_info "Setting up port-forwards..."
    
    # Kill existing port-forwards
    pkill -f "kubectl port-forward" 2>/dev/null || true
    sleep 1
    
    # Application
    kubectl port-forward svc/temp-proxy-api 8081:80 -n default &>/dev/null &
    
    if [ "$NO_MONITORING" = false ]; then
        # Prometheus
        kubectl port-forward svc/prometheus 9090:9090 -n monitoring &>/dev/null &
        # Grafana
        kubectl port-forward svc/grafana 3000:3000 -n monitoring &>/dev/null &
    fi
    
    sleep 3
    log_success "Port-forwards established"
}

# Print Docker Compose URLs
print_docker_urls() {
    local compose_file=$1
    echo ""
    echo -e "${GREEN}════════════════════════════════════════════════════════════${NC}"
    echo -e "${GREEN}  Deployment Complete! ${NC}"
    echo -e "${GREEN}════════════════════════════════════════════════════════════${NC}"
    echo ""
    echo -e "  ${CYAN}API:${NC}        http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"
    echo -e "  ${CYAN}Swagger:${NC}    http://localhost:8080/swagger-ui.html"
    echo -e "  ${CYAN}Health:${NC}     http://localhost:8080/actuator/health"
    echo -e "  ${CYAN}Metrics:${NC}    http://localhost:8080/actuator/prometheus"
    echo ""
    echo -e "  ${CYAN}Prometheus:${NC} http://localhost:9090"
    echo -e "  ${CYAN}Grafana:${NC}    http://localhost:3000 (admin/admin)"
    
    if [[ "$compose_file" == *"local"* ]]; then
        echo -e "  ${CYAN}Loki:${NC}       http://localhost:3100 (logs in Grafana)"
    else
        echo ""
        echo -e "  ${YELLOW}Note:${NC} Logs available via: docker logs temp-proxy-api -f"
    fi
    
    echo ""
    echo -e "  ${CYAN}Stop:${NC}       docker-compose -f $compose_file down"
    echo -e "  ${CYAN}Logs:${NC}       docker-compose -f $compose_file logs -f"
    echo ""
}

# Print Kubernetes URLs
print_k8s_urls() {
    echo ""
    echo -e "${GREEN}════════════════════════════════════════════════════════════${NC}"
    echo -e "${GREEN}  Kubernetes Deployment Complete! ${NC}"
    echo -e "${GREEN}════════════════════════════════════════════════════════════${NC}"
    echo ""
    echo -e "  ${CYAN}API:${NC}        http://localhost:8081/api/v1/temperature?lat=52.52&lon=13.41"
    echo -e "  ${CYAN}Swagger:${NC}    http://localhost:8081/swagger-ui.html"
    echo -e "  ${CYAN}Health:${NC}     http://localhost:8081/actuator/health"
    
    if [ "$NO_MONITORING" = false ]; then
        echo ""
        echo -e "  ${CYAN}Prometheus:${NC} http://localhost:9090"
        echo -e "  ${CYAN}Grafana:${NC}    http://localhost:3000 (admin/admin)"
    fi
    
    echo ""
    echo -e "  ${CYAN}Status:${NC}     kubectl get pods"
    echo -e "  ${CYAN}HPA:${NC}        kubectl get hpa"
    echo -e "  ${CYAN}Logs:${NC}       kubectl logs -l app=temp-proxy-api -f"
    echo -e "  ${CYAN}Destroy:${NC}    k3d cluster delete temp-proxy-api"
    echo ""
}

# Main
main() {
    echo ""
    echo -e "${CYAN}╔══════════════════════════════════════════════════════════════╗${NC}"
    echo -e "${CYAN}║     Temperature Proxy API - One-Click Deployment             ║${NC}"
    echo -e "${CYAN}╚══════════════════════════════════════════════════════════════╝${NC}"
    echo ""
    
    # Detect or use specified mode
    if [ -z "$MODE" ]; then
        detect_mode
    fi
    
    # Deploy based on mode
    case $MODE in
        docker)
            deploy_docker
            ;;
        k8s|kubernetes)
            deploy_k8s
            ;;
        *)
            log_error "Unknown mode: $MODE"
            exit 1
            ;;
    esac
}

main
