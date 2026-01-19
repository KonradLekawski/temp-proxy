.PHONY: help build test run docker-build docker-run local-cluster local-deploy local-destroy compose-up compose-down compose-monitoring clean stack-up stack-down stack-logs deploy stack-check stack-up-no-loki k8s-full k8s-monitoring k8s-port-forward

APP_NAME := temp-proxy-api
IMAGE_TAG := latest
K8S_CONTEXT := k3d-$(APP_NAME)

help: ## Show this help
	@grep -E '^[a-zA-Z0-9_-]+:.*## .*$$' $(MAKEFILE_LIST) | sort | awk 'BEGIN {FS = ":.*## "}; {printf "\033[36m%-20s\033[0m %s\n", $$1, $$2}'

# ==================== Build & Test ====================

build: ## Build the application
	./gradlew build -x test

test: ## Run tests
	./gradlew test

run: ## Run application locally
	./gradlew bootRun --args='--spring.profiles.active=local'

clean: ## Clean build artifacts
	./gradlew clean

# ==================== Docker ====================

docker-build: ## Build Docker image
	docker build -t $(APP_NAME):$(IMAGE_TAG) .

docker-run: docker-build ## Run application in Docker
	docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=local $(APP_NAME):$(IMAGE_TAG)

# ==================== One-Click Deployment ====================

deploy: ## Smart one-click deploy (auto-detect Docker or K8s)
	@./scripts/deploy.sh

deploy-docker: ## Deploy with Docker Compose (interactive)
	@./scripts/deploy.sh --mode docker

deploy-k8s: ## Deploy with Kubernetes (interactive)
	@./scripts/deploy.sh --mode k8s

# ==================== Local Stack (Docker Compose with Loki) ====================

stack-check: ## Check Docker Compose prerequisites
	@echo "Checking prerequisites..."
	@command -v docker >/dev/null 2>&1 || { echo "[ERROR] Docker not found"; exit 1; }
	@docker info >/dev/null 2>&1 || { echo "[ERROR] Docker not running"; exit 1; }
	@echo "[OK] Docker is running"
	@if docker plugin ls 2>/dev/null | grep -q "loki.*true"; then \
		echo "[OK] Loki Docker driver installed"; \
	else \
		echo "[WARN] Loki Docker driver not installed"; \
		echo "       Install with: docker plugin install grafana/loki-docker-driver:latest --alias loki --grant-all-permissions"; \
		echo "       Or use: make stack-up-no-loki"; \
	fi

stack-up: stack-check ## Start full local stack (App + Prometheus + Grafana + Loki)
	@if ! docker plugin ls 2>/dev/null | grep -q "loki.*true"; then \
		echo ""; \
		echo "[WARN] Loki driver not found. Use 'make stack-up-no-loki' or install driver first."; \
		echo ""; \
		exit 1; \
	fi
	@echo "=========================================="
	@echo "Starting full local stack with Loki..."
	@echo "=========================================="
	docker-compose -f docker-compose.local.yml up -d --build
	@echo ""
	@echo "Waiting for services to be healthy..."
	@sleep 8
	@echo ""
	@echo "=========================================="
	@echo "[OK] Local stack is running!"
	@echo "=========================================="
	@echo ""
	@echo "API:        http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"
	@echo "Swagger:    http://localhost:8080/swagger-ui.html"
	@echo "Health:     http://localhost:8080/actuator/health"
	@echo "Metrics:    http://localhost:8080/actuator/prometheus"
	@echo ""
	@echo "Prometheus: http://localhost:9090"
	@echo "Grafana:    http://localhost:3000 (admin/admin)"
	@echo "Loki:       http://localhost:3100 (logs in Grafana)"
	@echo "=========================================="

stack-up-no-loki: ## Start stack WITHOUT Loki driver (fallback)
	@echo "=========================================="
	@echo "Starting local stack (without Loki)..."
	@echo "=========================================="
	docker-compose -f docker-compose.simple.yml up -d --build
	@echo ""
	@echo "Waiting for services to be healthy..."
	@sleep 8
	@echo ""
	@echo "=========================================="
	@echo "[OK] Local stack is running!"
	@echo "=========================================="
	@echo ""
	@echo "API:        http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"
	@echo "Swagger:    http://localhost:8080/swagger-ui.html"
	@echo "Health:     http://localhost:8080/actuator/health"
	@echo "Metrics:    http://localhost:8080/actuator/prometheus"
	@echo ""
	@echo "Prometheus: http://localhost:9090"
	@echo "Grafana:    http://localhost:3000 (admin/admin)"
	@echo ""
	@echo "Logs:       docker logs temp-proxy-api -f"
	@echo "=========================================="

stack-down: ## Stop local stack
	docker-compose -f docker-compose.local.yml down 2>/dev/null || true
	docker-compose -f docker-compose.simple.yml down 2>/dev/null || true

stack-logs: ## Tail logs from local stack
	@if docker-compose -f docker-compose.local.yml ps 2>/dev/null | grep -q "Up"; then \
		docker-compose -f docker-compose.local.yml logs -f; \
	else \
		docker-compose -f docker-compose.simple.yml logs -f; \
	fi

stack-restart: ## Restart local stack
	@if docker-compose -f docker-compose.local.yml ps 2>/dev/null | grep -q "Up"; then \
		docker-compose -f docker-compose.local.yml restart; \
	else \
		docker-compose -f docker-compose.simple.yml restart; \
	fi

stack-status: ## Show status of local stack
	@docker-compose -f docker-compose.local.yml ps 2>/dev/null || docker-compose -f docker-compose.simple.yml ps 2>/dev/null || echo "No stack running"

# ==================== Docker Compose (Simple) ====================

compose-up: ## Start application only with docker-compose
	docker-compose up -d app

compose-down: ## Stop docker-compose services
	docker-compose down

compose-monitoring: ## Start with Prometheus + Grafana (profile)
	docker-compose --profile monitoring up -d

compose-logs: ## Tail logs
	docker-compose logs -f

# ==================== Local Kubernetes (k3d) ====================

local-cluster: ## Create local k3d cluster with metrics-server
	@if ! k3d cluster list | grep -q $(APP_NAME); then \
		echo "Creating k3d cluster..."; \
		k3d cluster create $(APP_NAME) \
			--port "8080:80@loadbalancer" \
			--agents 2 \
			--wait; \
		kubectl config use-context $(K8S_CONTEXT); \
		echo "Installing NGINX Ingress..."; \
		kubectl apply -f https://raw.githubusercontent.com/kubernetes/ingress-nginx/main/deploy/static/provider/cloud/deploy.yaml; \
		kubectl wait --namespace ingress-nginx --for=condition=ready pod --selector=app.kubernetes.io/component=controller --timeout=120s || true; \
		echo "Installing metrics-server for HPA..."; \
		kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml; \
		kubectl patch deployment metrics-server -n kube-system --type='json' -p='[{"op": "add", "path": "/spec/template/spec/containers/0/args/-", "value": "--kubelet-insecure-tls"}]' 2>/dev/null || true; \
		echo "Waiting for metrics-server..."; \
		kubectl rollout status deployment/metrics-server -n kube-system --timeout=120s || true; \
	else \
		echo "Cluster $(APP_NAME) already exists"; \
		kubectl config use-context $(K8S_CONTEXT); \
	fi

local-deploy: local-cluster docker-build ## Build and deploy to local k3d cluster
	@echo "Loading image to k3d..."
	k3d image import $(APP_NAME):$(IMAGE_TAG) -c $(APP_NAME)
	@echo "Deploying to Kubernetes..."
	kubectl apply -k k8s/
	@echo "Waiting for deployment..."
	kubectl rollout status deployment/$(APP_NAME) --timeout=120s
	@echo ""
	@echo "=========================================="
	@echo "Deployment complete!"
	@echo "API: http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"
	@echo "Swagger: http://localhost:8080/swagger-ui.html"
	@echo "Health: http://localhost:8080/actuator/health"
	@echo "Metrics: http://localhost:8080/actuator/prometheus"
	@echo "=========================================="

local-destroy: ## Delete local k3d cluster
	k3d cluster delete $(APP_NAME)

local-status: ## Show status of local k8s deployment
	@echo "=== Pods ==="
	kubectl get pods -l app=$(APP_NAME)
	@echo ""
	@echo "=== Services ==="
	kubectl get svc -l app=$(APP_NAME)
	@echo ""
	@echo "=== HPA ==="
	kubectl get hpa

local-logs: ## Tail logs from k8s pods
	kubectl logs -l app=$(APP_NAME) -f --all-containers

# ==================== Kubernetes Full Stack ====================

k8s-full: local-cluster docker-build ## Full K8s deployment with monitoring
	@echo "Loading image to k3d..."
	k3d image import $(APP_NAME):$(IMAGE_TAG) -c $(APP_NAME)
	@echo "Installing kube-state-metrics..."
	kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/cluster-role.yaml 2>/dev/null || true
	kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/cluster-role-binding.yaml 2>/dev/null || true
	kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/service-account.yaml 2>/dev/null || true
	kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/deployment.yaml 2>/dev/null || true
	kubectl apply -f https://raw.githubusercontent.com/kubernetes/kube-state-metrics/main/examples/standard/service.yaml 2>/dev/null || true
	@echo "Deploying application..."
	kubectl apply -k k8s/
	@echo "Deploying monitoring stack..."
	kubectl apply -f k8s/monitoring.yaml
	kubectl delete configmap grafana-dashboard -n monitoring 2>/dev/null || true
	kubectl create configmap grafana-dashboard --from-file=infra/grafana/dashboards/temp-proxy-api.json -n monitoring
	@echo "Waiting for deployments..."
	kubectl rollout status deployment/$(APP_NAME) --timeout=120s
	kubectl rollout status deployment/prometheus -n monitoring --timeout=120s 2>/dev/null || true
	kubectl rollout status deployment/grafana -n monitoring --timeout=120s 2>/dev/null || true
	@echo ""
	@$(MAKE) k8s-port-forward
	@echo ""
	@echo "=========================================="
	@echo "[OK] Kubernetes Full Stack Deployed!"
	@echo "=========================================="
	@echo ""
	@echo "API:        http://localhost:8081/api/v1/temperature?lat=52.52&lon=13.41"
	@echo "Swagger:    http://localhost:8081/swagger-ui.html"
	@echo "Health:     http://localhost:8081/actuator/health"
	@echo ""
	@echo "Prometheus: http://localhost:9090"
	@echo "Grafana:    http://localhost:3000 (admin/admin)"
	@echo ""
	@echo "Commands:"
	@echo "   Status:  make local-status"
	@echo "   Logs:    make local-logs"
	@echo "   Destroy: make local-destroy"
	@echo "=========================================="

k8s-monitoring: ## Deploy monitoring stack to K8s (Prometheus + Grafana + Loki)
	@echo "Deploying monitoring stack..."
	kubectl apply -f k8s/monitoring.yaml
	kubectl delete configmap grafana-dashboard -n monitoring 2>/dev/null || true
	kubectl create configmap grafana-dashboard --from-file=infra/grafana/dashboards/temp-proxy-api.json -n monitoring
	kubectl rollout status deployment/prometheus -n monitoring --timeout=120s
	kubectl rollout status deployment/grafana -n monitoring --timeout=120s
	@echo "[OK] Monitoring stack deployed"

k8s-port-forward: ## Start port-forwards for K8s services
	@echo "Setting up port-forwards..."
	@pkill -f "kubectl port-forward" 2>/dev/null || true
	@sleep 1
	@kubectl port-forward svc/temp-proxy-api 8081:80 -n default &>/dev/null &
	@kubectl port-forward svc/prometheus 9090:9090 -n monitoring &>/dev/null &
	@kubectl port-forward svc/grafana 3000:3000 -n monitoring &>/dev/null &
	@sleep 3
	@echo "[OK] Port-forwards established"
	@echo "     API:        localhost:8081"
	@echo "     Prometheus: localhost:9090"
	@echo "     Grafana:    localhost:3000"

k8s-port-forward-stop: ## Stop all port-forwards
	@pkill -f "kubectl port-forward" 2>/dev/null || true
	@echo "[OK] Port-forwards stopped"

# ==================== Utilities ====================

curl-test: ## Test the API with curl
	@echo "Testing temperature endpoint..."
	curl -s "http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41" | jq .

curl-health: ## Check health endpoint
	curl -s "http://localhost:8080/actuator/health" | jq .

curl-metrics: ## Get Prometheus metrics
	curl -s "http://localhost:8080/actuator/prometheus" | head -50

generate-load: ## Generate test load for metrics (simple curl)
	@echo "Generating load (100 requests)..."
	@for i in $$(seq 1 100); do \
		curl -s "http://localhost:8080/api/v1/temperature?lat=52.$$((RANDOM % 100))&lon=13.$$((RANDOM % 100))" > /dev/null; \
		echo -n "."; \
	done
	@echo ""
	@echo "Done! Check Grafana dashboard."

# ==================== Load Testing (k6) ====================

load-test: ## Run basic load test with k6 (10 VUs, 60s)
	@echo "Starting load test..."
	@command -v k6 >/dev/null 2>&1 || { echo "k6 not found. Install with: brew install k6"; exit 1; }
	K6_TARGET_URL=$${K6_TARGET_URL:-http://localhost:8080} \
	K6_DURATION=$${K6_DURATION:-60s} \
	K6_VUS=$${K6_VUS:-10} \
	K6_PATTERN=$${K6_PATTERN:-steady} \
	K6_REGION=$${K6_REGION:-mixed} \
	k6 run load-test/load-generator.js

load-test-europe: ## Load test with European traffic
	K6_REGION=europe $(MAKE) load-test

load-test-americas: ## Load test with Americas traffic
	K6_REGION=americas $(MAKE) load-test

load-test-asia: ## Load test with Asia-Pacific traffic
	K6_REGION=asia $(MAKE) load-test

load-test-random: ## Load test with random coordinates
	K6_REGION=random $(MAKE) load-test

load-test-ramp: ## Load test with ramp-up pattern
	K6_PATTERN=ramp $(MAKE) load-test

load-test-spike: ## Load test with spike pattern
	K6_PATTERN=spike K6_VUS=50 $(MAKE) load-test

load-test-wave: ## Load test with wave pattern
	K6_PATTERN=wave $(MAKE) load-test

load-test-heavy: ## Heavy load test (50 VUs, 5 minutes)
	K6_VUS=50 K6_DURATION=300s K6_PATTERN=ramp $(MAKE) load-test

load-test-stress: ## Stress test (100 VUs, 3 minutes, spike) - may hit upstream rate limits
	K6_VUS=100 K6_DURATION=180s K6_PATTERN=spike $(MAKE) load-test

load-test-gentle: ## Gentle load test (5 VUs, 2 min, high cache) - no rate limits
	@echo "=========================================="
	@echo "Gentle Load Test - Cache-friendly, no limits"
	@echo "=========================================="
	@echo "  VUs: 5 (low concurrency)"
	@echo "  Duration: 2 minutes"
	@echo "  Cache mode: high (5 fixed locations)"
	@echo "  Expected: ~100% cache hits after warmup"
	@echo "  Rate limits: none triggered"
	@echo "=========================================="
	@echo "Warming up cache..."
	@$(MAKE) -s cache-warmup
	@echo ""
	K6_VUS=5 K6_DURATION=120s K6_CACHE_MODE=high K6_PATTERN=steady $(MAKE) load-test

load-test-demo: ## Demo load test (3 VUs, 1 min) - perfect for presentations
	@$(MAKE) -s cache-warmup
	K6_VUS=3 K6_DURATION=60s K6_CACHE_MODE=high K6_PATTERN=steady $(MAKE) load-test

cache-warmup: ## Warm up cache with 5 fixed locations (used by gentle/demo tests)
	@TARGET=$${K6_TARGET_URL:-http://localhost:8080}; \
	echo "Warming up cache at $$TARGET..."; \
	for coords in "52.52,13.41" "51.51,-0.13" "48.86,2.35" "35.68,139.69" "40.71,-74.01"; do \
		lat=$$(echo $$coords | cut -d',' -f1); \
		lon=$$(echo $$coords | cut -d',' -f2); \
		curl -sf "$$TARGET/api/v1/temperature?lat=$$lat&lon=$$lon" > /dev/null && echo -n "." || echo -n "x"; \
		sleep 1; \
	done; \
	echo " Done!"

load-test-stress-cached: ## Stress test with high cache mode (50 VUs, 2 min) - no upstream rate limits
	K6_VUS=50 K6_DURATION=120s K6_CACHE_MODE=high K6_PATTERN=steady $(MAKE) load-test

load-test-max: ## Maximum throughput test (100 VUs, high cache, 3 min)
	K6_VUS=100 K6_DURATION=180s K6_CACHE_MODE=high K6_PATTERN=steady $(MAKE) load-test

load-test-spike-cached: ## Spike test with high cache mode (safe for upstream)
	K6_VUS=100 K6_DURATION=120s K6_CACHE_MODE=high K6_PATTERN=spike $(MAKE) load-test

# ==================== Autoscaling Test ====================

autoscaling-test: ## Run full autoscaling validation test (requires k3d cluster)
	@echo "Starting autoscaling test..."
	./load-test/autoscaling-test.sh

autoscaling-test-dry-run: ## Preview autoscaling test configuration
	./load-test/autoscaling-test.sh --dry-run

autoscaling-test-quick: ## Quick autoscaling test (shorter duration)
	./load-test/autoscaling-test.sh --duration 60s --vus 50 --scale-up-wait 60 --scale-down-wait 120
