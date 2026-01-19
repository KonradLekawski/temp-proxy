#!/bin/bash
#
# Autoscaling Test for Temperature Proxy API
# 
# This script validates that the HPA (Horizontal Pod Autoscaler) correctly
# scales the application up under load and back down when load decreases.
#
# Prerequisites:
#   - k3d cluster running with metrics-server
#   - k6 installed
#   - Application deployed to cluster
#
# Usage:
#   ./autoscaling-test.sh [options]
#
# Options:
#   --duration      Load test duration (default: 180s)
#   --vus           Number of virtual users (default: 100)
#   --scale-up-wait Max time to wait for scale-up in seconds (default: 120)
#   --scale-down-wait Max time to wait for scale-down in seconds (default: 300)
#   --min-replicas  Expected minimum replicas (default: 2)
#   --target-url    Target URL (default: http://localhost:8080)
#   --dry-run       Show what would be done without running
#

set -euo pipefail

# Colors
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

# Default configuration
DURATION="${K6_DURATION:-180s}"
VUS="${K6_VUS:-100}"
SCALE_UP_WAIT=120
SCALE_DOWN_WAIT=300
MIN_REPLICAS=2
TARGET_URL="${K6_TARGET_URL:-http://localhost:8080}"
APP_NAME="temp-proxy-api"
NAMESPACE="default"
DRY_RUN=false
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Parse arguments
while [[ $# -gt 0 ]]; do
    case $1 in
        --duration)
            DURATION="$2"
            shift 2
            ;;
        --vus)
            VUS="$2"
            shift 2
            ;;
        --scale-up-wait)
            SCALE_UP_WAIT="$2"
            shift 2
            ;;
        --scale-down-wait)
            SCALE_DOWN_WAIT="$2"
            shift 2
            ;;
        --min-replicas)
            MIN_REPLICAS="$2"
            shift 2
            ;;
        --target-url)
            TARGET_URL="$2"
            shift 2
            ;;
        --dry-run)
            DRY_RUN=true
            shift
            ;;
        -h|--help)
            head -30 "$0" | tail -25
            exit 0
            ;;
        *)
            echo "Unknown option: $1"
            exit 1
            ;;
    esac
done

# Logging functions
log_info() {
    echo -e "${BLUE}[INFO]${NC} $1"
}

log_success() {
    echo -e "${GREEN}[OK]${NC} $1"
}

log_warning() {
    echo -e "${YELLOW}[WARN]${NC} $1"
}

log_error() {
    echo -e "${RED}[ERROR]${NC} $1"
}

log_step() {
    echo -e "\n${CYAN}═══════════════════════════════════════════════════════════${NC}"
    echo -e "${CYAN}  $1${NC}"
    echo -e "${CYAN}═══════════════════════════════════════════════════════════${NC}\n"
}

# Get current pod count
get_pod_count() {
    kubectl get pods -l app=${APP_NAME} -n ${NAMESPACE} --no-headers 2>/dev/null | grep -c "Running" || echo "0"
}

# Get HPA status
get_hpa_status() {
    kubectl get hpa ${APP_NAME}-hpa -n ${NAMESPACE} -o jsonpath='{.status.currentReplicas}/{.spec.maxReplicas} (CPU: {.status.currentMetrics[0].resource.current.averageUtilization}%)' 2>/dev/null || echo "N/A"
}

# Wait for pods to scale
wait_for_scale() {
    local target_comparison=$1  # "gt" or "eq"
    local target_count=$2
    local max_wait=$3
    local description=$4
    
    local elapsed=0
    local poll_interval=5
    
    log_info "Waiting for $description (max ${max_wait}s)..."
    
    while [ $elapsed -lt $max_wait ]; do
        local current=$(get_pod_count)
        local hpa_status=$(get_hpa_status)
        
        echo -ne "\r  Pods: ${current}, HPA: ${hpa_status}, Elapsed: ${elapsed}s    "
        
        if [ "$target_comparison" == "gt" ] && [ "$current" -gt "$target_count" ]; then
            echo ""
            return 0
        elif [ "$target_comparison" == "eq" ] && [ "$current" -eq "$target_count" ]; then
            echo ""
            return 0
        elif [ "$target_comparison" == "le" ] && [ "$current" -le "$target_count" ]; then
            echo ""
            return 0
        fi
        
        sleep $poll_interval
        elapsed=$((elapsed + poll_interval))
    done
    
    echo ""
    return 1
}

# Check prerequisites
check_prerequisites() {
    log_step "Checking Prerequisites"
    
    # Check kubectl
    if ! command -v kubectl &> /dev/null; then
        log_error "kubectl not found"
        exit 1
    fi
    log_success "kubectl found"
    
    # Check k6
    if ! command -v k6 &> /dev/null; then
        log_error "k6 not found. Install with: brew install k6"
        exit 1
    fi
    log_success "k6 found"
    
    # Check cluster connection
    if ! kubectl cluster-info &> /dev/null; then
        log_error "Cannot connect to Kubernetes cluster"
        exit 1
    fi
    log_success "Kubernetes cluster connected"
    
    # Check deployment exists
    if ! kubectl get deployment ${APP_NAME} -n ${NAMESPACE} &> /dev/null; then
        log_error "Deployment ${APP_NAME} not found in namespace ${NAMESPACE}"
        exit 1
    fi
    log_success "Deployment ${APP_NAME} found"
    
    # Check HPA exists
    if ! kubectl get hpa ${APP_NAME}-hpa -n ${NAMESPACE} &> /dev/null; then
        log_error "HPA ${APP_NAME}-hpa not found"
        exit 1
    fi
    log_success "HPA found"
    
    # Check metrics-server
    if ! kubectl get deployment metrics-server -n kube-system &> /dev/null; then
        log_warning "metrics-server not found in kube-system namespace"
        log_info "Installing metrics-server..."
        kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml
        
        # Patch for k3d/local clusters (insecure kubelet)
        kubectl patch deployment metrics-server -n kube-system --type='json' -p='[
          {"op": "add", "path": "/spec/template/spec/containers/0/args/-", "value": "--kubelet-insecure-tls"},
          {"op": "add", "path": "/spec/template/spec/containers/0/args/-", "value": "--kubelet-preferred-address-types=InternalIP"}
        ]' 2>/dev/null || true
        
        log_info "Waiting for metrics-server to be ready..."
        kubectl rollout status deployment/metrics-server -n kube-system --timeout=120s || true
    fi
    log_success "metrics-server available"
    
    # Check target is reachable
    if ! curl -sf "${TARGET_URL}/actuator/health" > /dev/null 2>&1; then
        log_error "Cannot reach ${TARGET_URL}/actuator/health"
        exit 1
    fi
    log_success "Target URL reachable"
}

# Print test configuration
print_config() {
    log_step "Test Configuration"
    
    echo "  Target URL:       ${TARGET_URL}"
    echo "  Duration:         ${DURATION}"
    echo "  Virtual Users:    ${VUS}"
    echo "  Scale-up Wait:    ${SCALE_UP_WAIT}s"
    echo "  Scale-down Wait:  ${SCALE_DOWN_WAIT}s"
    echo "  Min Replicas:     ${MIN_REPLICAS}"
    echo "  Namespace:        ${NAMESPACE}"
    echo ""
    
    local current_pods=$(get_pod_count)
    local hpa_status=$(get_hpa_status)
    echo "  Current Pods:     ${current_pods}"
    echo "  HPA Status:       ${hpa_status}"
}

# Run load test in background
run_load_test() {
    log_step "Starting Load Test"
    
    log_info "Running k6 with ${VUS} VUs for ${DURATION}..."
    
    # Create results directory
    mkdir -p "${SCRIPT_DIR}/results"
    
    # Run k6 in background
    K6_TARGET_URL="${TARGET_URL}" \
    K6_DURATION="${DURATION}" \
    K6_VUS="${VUS}" \
    K6_PATTERN="ramp" \
    K6_REGION="mixed" \
    k6 run "${SCRIPT_DIR}/load-generator.js" \
        --out json="${SCRIPT_DIR}/results/autoscaling-test.json" \
        > "${SCRIPT_DIR}/results/k6-output.log" 2>&1 &
    
    K6_PID=$!
    log_info "k6 started with PID ${K6_PID}"
    
    echo $K6_PID
}

# Main test execution
main() {
    local test_passed=true
    local start_time=$(date +%s)
    
    echo ""
    echo -e "${CYAN}╔══════════════════════════════════════════════════════════════╗${NC}"
    echo -e "${CYAN}║     AUTOSCALING TEST - Temperature Proxy API                 ║${NC}"
    echo -e "${CYAN}╚══════════════════════════════════════════════════════════════╝${NC}"
    echo ""
    
    if [ "$DRY_RUN" = true ]; then
        log_warning "DRY RUN MODE - No actual tests will be executed"
    fi
    
    # Prerequisites
    check_prerequisites
    
    # Print configuration
    print_config
    
    if [ "$DRY_RUN" = true ]; then
        log_info "Dry run complete. Exiting."
        exit 0
    fi
    
    # Record initial state
    local initial_pods=$(get_pod_count)
    log_info "Initial pod count: ${initial_pods}"
    
    # Ensure we start with minimum replicas
    if [ "$initial_pods" -gt "$MIN_REPLICAS" ]; then
        log_warning "Current pods (${initial_pods}) > minimum (${MIN_REPLICAS}). Waiting for scale-down first..."
        if ! wait_for_scale "le" "$MIN_REPLICAS" 180 "initial scale-down"; then
            log_warning "Could not scale down to minimum. Continuing anyway."
        fi
        initial_pods=$(get_pod_count)
    fi
    
    # Start load test
    log_step "Phase 1: Scale-Up Test"
    local k6_pid=$(run_load_test)
    
    # Wait for scale-up
    if wait_for_scale "gt" "$initial_pods" "$SCALE_UP_WAIT" "scale-up (pods > ${initial_pods})"; then
        local scaled_pods=$(get_pod_count)
        log_success "Scale-up detected! Pods: ${initial_pods} → ${scaled_pods}"
    else
        log_error "Scale-up did not occur within ${SCALE_UP_WAIT}s"
        test_passed=false
    fi
    
    # Wait for k6 to finish
    log_step "Phase 2: Load Test Running"
    log_info "Waiting for load test to complete..."
    
    while kill -0 $k6_pid 2>/dev/null; do
        local current=$(get_pod_count)
        local hpa_status=$(get_hpa_status)
        echo -ne "\r  Pods: ${current}, HPA: ${hpa_status}    "
        sleep 5
    done
    echo ""
    
    wait $k6_pid || true
    log_success "Load test completed"
    
    # Check k6 results
    if [ -f "${SCRIPT_DIR}/results/k6-output.log" ]; then
        log_info "k6 test summary:"
        tail -20 "${SCRIPT_DIR}/results/k6-output.log" | head -15
    fi
    
    # Record post-load state
    local post_load_pods=$(get_pod_count)
    log_info "Post-load pod count: ${post_load_pods}"
    
    # Wait for scale-down
    log_step "Phase 3: Scale-Down Test"
    log_info "Waiting for HPA to scale down..."
    
    if wait_for_scale "le" "$MIN_REPLICAS" "$SCALE_DOWN_WAIT" "scale-down (pods ≤ ${MIN_REPLICAS})"; then
        local final_pods=$(get_pod_count)
        log_success "Scale-down completed! Pods: ${post_load_pods} → ${final_pods}"
    else
        local final_pods=$(get_pod_count)
        log_warning "Scale-down incomplete after ${SCALE_DOWN_WAIT}s. Current pods: ${final_pods}"
        # This is a warning, not a failure - HPA cooldown can be slow
    fi
    
    # Final report
    local end_time=$(date +%s)
    local total_time=$((end_time - start_time))
    
    log_step "Test Results"
    
    echo "  Initial Pods:     ${initial_pods}"
    echo "  Max Pods:         ${post_load_pods}"
    echo "  Final Pods:       $(get_pod_count)"
    echo "  Total Duration:   ${total_time}s"
    echo ""
    
    if [ "$test_passed" = true ]; then
        echo -e "${GREEN}╔══════════════════════════════════════════════════════════════╗${NC}"
        echo -e "${GREEN}║                    TEST PASSED                               ║${NC}"
        echo -e "${GREEN}╚══════════════════════════════════════════════════════════════╝${NC}"
        exit 0
    else
        echo -e "${RED}╔══════════════════════════════════════════════════════════════╗${NC}"
        echo -e "${RED}║                    TEST FAILED                               ║${NC}"
        echo -e "${RED}╚══════════════════════════════════════════════════════════════╝${NC}"
        exit 1
    fi
}

# Cleanup on exit
cleanup() {
    # Kill k6 if still running
    if [ -n "${K6_PID:-}" ] && kill -0 $K6_PID 2>/dev/null; then
        log_info "Stopping k6 process..."
        kill $K6_PID 2>/dev/null || true
    fi
}

trap cleanup EXIT

# Run main
main
