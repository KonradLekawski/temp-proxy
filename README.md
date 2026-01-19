# Temperature Proxy API

REST API that fetches current temperature from Open-Meteo and returns a normalized response.

## Features

- **API**: Real-time temperature and wind data from Open-Meteo
- **Caching**: Grid-based coordinate caching with configurable precision (0.01° - 0.1°)
- **Rate Limiting**: Per-IP rate limiting with Bucket4j
- **Circuit Breaker**: Resilience4j circuit breaker protecting upstream calls
- **Observability**: Prometheus metrics, Grafana dashboard, Loki logs, request tracing
- **Resilience**: Timeouts, retries with exponential backoff
- **DevOps**: Docker, Kubernetes with HPA, load testing with k6

## Quick Start

### Which deployment mode should I use?

| Mode | Best For | Prerequisites | Features |
|------|----------|---------------|----------|
| **Java** | Development | Java 21 | Fast startup, no containers |
| **Docker Compose** | Testing/Demo | Docker | Full monitoring, easy setup |
| **Kubernetes** | Production-like | Docker, k3d, kubectl | HPA, scaling, K8s metrics |

### One-Click Deployment (Recommended)

```bash
# Smart auto-detection - picks best mode for your system
./scripts/deploy.sh

# Or force a specific mode:
./scripts/deploy.sh --mode docker   # Docker Compose
./scripts/deploy.sh --mode k8s      # Kubernetes
```

---

### Option 1: Local Development (Java only)

```bash
# Requires: Java 21
./gradlew bootRun --args='--spring.profiles.active=local'
```

**Access:** http://localhost:8080

---

### Option 2: Docker Compose (with Monitoring)

#### With Loki (Full Features)
```bash
# One-time: Install Loki Docker driver
docker plugin install grafana/loki-docker-driver:latest --alias loki --grant-all-permissions

# Start stack
make stack-up
```

#### Without Loki (Simpler)
```bash
# No additional setup required
make stack-up-no-loki
```

**Services:**
| Service | URL | Notes |
|---------|-----|-------|
| API | http://localhost:8080 | Main endpoint |
| Swagger | http://localhost:8080/swagger-ui.html | API docs |
| Grafana | http://localhost:3000 | admin/admin |
| Prometheus | http://localhost:9090 | Metrics |

**Stop:**
```bash
make stack-down
```

---

### Option 3: Kubernetes (k3d) - Full Stack

```bash
# ONE-CLICK: Creates cluster + deploys app + monitoring
make k8s-full

# Or step by step:
make local-cluster     # Create k3d cluster
make local-deploy      # Deploy app only
make k8s-monitoring    # Deploy Prometheus/Grafana
make k8s-port-forward  # Setup port-forwards
```

**Services (via port-forward):**
| Service | URL | Notes |
|---------|-----|-------|
| API | http://localhost:8081 | Main endpoint |
| Grafana | http://localhost:3000 | admin/admin |
| Prometheus | http://localhost:9090 | Metrics |

**Manage:**
```bash
make local-status      # Check pods, services, HPA
make local-logs        # Tail application logs
make local-destroy     # Delete cluster
```

---

### Quick Test

```bash
# Test the API
curl "http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"

# Check health
curl "http://localhost:8080/actuator/health"
```

## API Usage

### Get Temperature

```bash
curl "http://localhost:8080/api/v1/temperature?lat=52.52&lon=13.41"
```

**Response:**
```json
{
  "location": { "lat": 52.52, "lon": 13.41 },
  "current": {
    "temperatureC": 5.2,
    "windSpeedKmh": 12.3
  },
  "source": "open-meteo",
  "retrievedAt": "2026-01-18T10:12:54Z"
}
```

### Error Responses

| Code | HTTP Status | Description |
|------|-------------|-------------|
| `VALIDATION_ERROR` | 400 | Invalid lat/lon values |
| `RATE_LIMIT_EXCEEDED` | 429 | Too many requests |
| `UPSTREAM_ERROR` | 502 | Open-Meteo API error |
| `UPSTREAM_TIMEOUT` | 504 | Open-Meteo API timeout |
| `INTERNAL_ERROR` | 500 | Unexpected server error |

**Example error:**
```json
{
  "code": "VALIDATION_ERROR",
  "message": "Latitude must be between -90 and 90",
  "requestId": "abc123",
  "timestamp": "2026-01-18T10:12:54Z"
}
```

## Endpoints

| Endpoint | Description |
|----------|-------------|
| `GET /api/v1/temperature?lat=&lon=` | Get current temperature |
| `GET /actuator/health` | Health check |
| `GET /actuator/prometheus` | Prometheus metrics |
| `GET /swagger-ui.html` | OpenAPI documentation |

## Configuration

| Property | Default | Description |
|----------|---------|-------------|
| `app.open-meteo.timeout-ms` | `1000` | Upstream request timeout |
| `app.open-meteo.retry.max-attempts` | `2` | Max retry attempts |
| `app.cache.ttl-seconds` | `60` | Cache TTL |
| `app.cache.grid-precision` | `0.01` | Coordinate grid precision (degrees) |
| `app.rate-limit.requests-per-minute` | `60` | Rate limit per IP |

### Cache Grid Precision

Coordinates are quantized to a grid for efficient caching:

| Precision | Approx. Grid Size |
|-----------|-------------------|
| 0.01° | ~1.1 km |
| 0.05° | ~5.5 km |
| 0.1° | ~11 km |

## Load Testing

The project includes an intelligent k6-based load generator with geographic regions simulation.

> **Note:** Open-Meteo free API has rate limits (~10 req/s). Use 3-5 VUs for realistic testing without triggering upstream rate limiting. Higher VUs will demonstrate circuit breaker behavior.

### Quick Load Test

```bash
# Requires: k6
make load-test
```

### Gentle Load Tests (Recommended for demos)

These tests use high cache mode (5 fixed locations) with automatic cache warmup.
No rate limits triggered, ~100% cache hits.

```bash
make load-test-gentle    # 5 VUs, 2 min - gentle, cache-friendly
make load-test-demo      # 3 VUs, 1 min - perfect for presentations
make cache-warmup        # Just warm up cache (run before other tests)
```

### Regional Load Tests

```bash
make load-test-europe    # European cities
make load-test-americas  # Americas cities  
make load-test-asia      # Asia-Pacific cities
```

### Stress & Spike Tests

```bash
make load-test-spike     # Spike pattern (50 VUs)
make load-test-stress    # Stress test (100 VUs, 3 min)
make load-test-heavy     # Heavy load (50 VUs, 5 min)
```

### Custom Configuration

```bash
K6_VUS=30 K6_DURATION=120s K6_REGION=europe K6_PATTERN=ramp make load-test
```

**Environment variables:**
- `K6_VUS` - Virtual users (default: 10)
- `K6_DURATION` - Test duration (default: 60s)
- `K6_PATTERN` - Traffic pattern: steady, ramp, spike, wave (default: steady)
- `K6_REGION` - Region: europe, americas, asia, mixed, random (default: mixed)

### Autoscaling Test

Validates HPA behavior in Kubernetes:

```bash
make autoscaling-test
```

## Monitoring

### Grafana Dashboard

Access at http://localhost:3000 (admin/admin) when running with `make stack-up`.

**KPI Bar (top):**
- Instances | Req/s | P95 Latency | Error Rate | Cache Hit | Circuit Breaker | Rate Limited | Uptime

**Panels:**
- **Traffic**: Request rate by status (stacked), status distribution (donut)
- **Latency & Resilience**: Response time (p50/p95/p99), circuit breaker calls
- **JVM & System** (collapsed): Heap memory, CPU, threads, GC, classes
- **Upstream** (collapsed): Open-Meteo latency, success/error counts
- **Logs**: Application logs (requires Loki)

### Custom Metrics

| Metric | Description |
|--------|-------------|
| `upstream_latency_seconds` | Open-Meteo call latency histogram |
| `upstream_errors_total` | Upstream error counter |
| `upstream_success_total` | Successful upstream calls |
| `cache_hit_total` | Cache hit counter |
| `cache_miss_total` | Cache miss counter |
| `resilience4j_circuitbreaker_state` | Circuit breaker state (0=CLOSED, 1=HALF_OPEN, 2=OPEN) |
| `resilience4j_circuitbreaker_calls_*` | Circuit breaker call statistics |

## Development

### Prerequisites

#### Required

| Tool | Version | Installation | Purpose |
|------|---------|--------------|---------|
| **Java** | 21+ | `brew install openjdk@21` | Runtime & build |
| **Docker** | 20.10+ | [Docker Desktop](https://www.docker.com/products/docker-desktop) | Containerization |

#### Optional (for full features)

| Tool | Version | Installation | Purpose |
|------|---------|--------------|---------|
| **k6** | 0.45+ | `brew install k6` | Load testing |
| **k3d** | 5.0+ | `brew install k3d` | Local Kubernetes |
| **kubectl** | 1.25+ | `brew install kubectl` | K8s management |
| **make** | - | Built-in (macOS/Linux) | Build automation |

#### Verify Installation

```bash
# Check Java
java -version   # Should show Java 21+

# Check Docker
docker --version
docker info     # Should show daemon running

# Check optional tools
k6 version      # For load testing
k3d version     # For local K8s
kubectl version --client
```

#### Quick Setup (macOS)

```bash
# Install all dependencies via Homebrew
brew install openjdk@21 k6 k3d kubectl

# Install Docker Desktop
brew install --cask docker

# Link Java (if needed)
sudo ln -sfn $(brew --prefix)/opt/openjdk@21/libexec/openjdk.jdk /Library/Java/JavaVirtualMachines/openjdk-21.jdk
```

#### Quick Setup (Linux - Ubuntu/Debian)

```bash
# Java 21
sudo apt install openjdk-21-jdk

# Docker
sudo apt install docker.io docker-compose
sudo usermod -aG docker $USER

# k6
sudo gpg -k
sudo gpg --no-default-keyring --keyring /usr/share/keyrings/k6-archive-keyring.gpg --keyserver hkp://keyserver.ubuntu.com:80 --recv-keys C5AD17C747E3415A3642D57D77C6C491D6AC1D69
echo "deb [signed-by=/usr/share/keyrings/k6-archive-keyring.gpg] https://dl.k6.io/deb stable main" | sudo tee /etc/apt/sources.list.d/k6.list
sudo apt update && sudo apt install k6

# k3d
curl -s https://raw.githubusercontent.com/k3d-io/k3d/main/install.sh | bash
```

### Build & Test

```bash
./gradlew build    # Build
./gradlew test     # Run tests
```

### Make Commands

```bash
# One-Click Deployment
make deploy               # Smart auto-detect (Docker or K8s)
make deploy-docker        # Force Docker Compose mode
make deploy-k8s           # Force Kubernetes mode

# Development
make run                  # Run locally with Java
make test                 # Run tests
make build                # Build JAR

# Docker Compose
make stack-up             # Full stack with Loki (requires driver)
make stack-up-no-loki     # Full stack without Loki (simpler)
make stack-down           # Stop stack
make stack-logs           # View logs
make stack-check          # Check prerequisites

# Kubernetes (k3d)
make k8s-full             # ONE-CLICK: Cluster + App + Monitoring
make local-cluster        # Create k3d cluster only
make local-deploy         # Deploy app only
make k8s-monitoring       # Deploy Prometheus/Grafana
make k8s-port-forward     # Setup port-forwards
make local-destroy        # Delete cluster
make local-status         # Show pods, services, HPA

# Load Testing
make load-test            # Basic load test (10 VUs)
make load-test-spike      # Spike test (50 VUs)
make load-test-stress-cached  # High cache mode (no upstream limits)
make autoscaling-test     # Full HPA validation

# Utilities
make curl-test            # Test API
make curl-health          # Check health
make help                 # Show all commands
```

## Architecture

```
┌─────────────┐     ┌─────────────────────────────────────────────┐
│   Client    │────▶│              Temperature API                │
└─────────────┘     │  ┌────────────────────────────────────────┐ │
                    │  │ Controller                              │ │
                    │  │ - Validation (@Min/@Max)                │ │
                    │  │ - Rate limiting (Bucket4j)              │ │
                    │  │ - Request ID tracking                   │ │
                    │  └───────────────────┬────────────────────┘ │
                    │                      ▼                      │
                    │  ┌────────────────────────────────────────┐ │
                    │  │ Service                                 │ │
                    │  │ - Coordinate quantization (grid)        │ │
                    │  │ - Cache lookup/store                    │ │
                    │  └───────────────────┬────────────────────┘ │
                    │          ┌───────────┴───────────┐          │
                    │          ▼                       ▼          │
                    │  ┌──────────────┐     ┌──────────────────┐  │
                    │  │  Caffeine    │     │  OpenMeteo       │  │
                    │  │  Cache       │     │  Client          │  │
                    │  │  (60s TTL)   │     │  (WebClient)     │  │
                    │  └──────────────┘     └────────┬─────────┘  │
                    └───────────────────────────────┼─────────────┘
                                                    ▼
                                          ┌─────────────────┐
                                          │  Open-Meteo API │
                                          │  (1s timeout)   │
                                          └─────────────────┘
```

## Project Structure

```
├── src/main/java/org/example/tempproxyapi/
│   ├── api/                  # REST controllers, filters, exception handlers
│   ├── config/               # Spring configuration classes
│   ├── domain/               # DTOs and domain models
│   ├── exception/            # Custom exceptions
│   ├── infra/openmeteo/      # Open-Meteo client
│   └── service/              # Business logic, caching, rate limiting
├── src/main/resources/
│   ├── application.yml       # Main config
│   ├── application-local.yml # Local profile
│   ├── application-prod.yml  # Production profile
│   └── application-test.yml  # Test profile
├── src/test/                 # Integration tests
├── k8s/                      # Kubernetes manifests
│   ├── deployment.yaml       # App deployment
│   ├── hpa.yaml              # Horizontal Pod Autoscaler
│   └── monitoring.yaml       # Prometheus, Grafana, Loki
├── infra/                    # Monitoring config
│   ├── prometheus/           # Prometheus config
│   └── grafana/              # Grafana dashboards & datasources
├── load-test/                # k6 load testing scripts
│   ├── load-generator.js     # Main k6 script
│   └── autoscaling-test.sh   # HPA validation script
├── scripts/
│   └── deploy.sh             # One-click deployment script
├── Dockerfile                # Multi-stage Docker build
├── docker-compose.yml        # Basic Docker Compose
├── docker-compose.local.yml  # Full stack with Loki
├── docker-compose.simple.yml # Stack without Loki (fallback)
└── Makefile                  # Build automation
```

## Troubleshooting

### Docker Issues

#### "Docker daemon not running"
```bash
# macOS
open -a Docker
# Wait 30s for Docker to start

# Linux
sudo systemctl start docker
```

#### "Loki driver not found"
```bash
# Option 1: Install the driver
docker plugin install grafana/loki-docker-driver:latest --alias loki --grant-all-permissions

# Option 2: Use simple mode (no Loki)
make stack-up-no-loki
```

#### "Port already in use"
```bash
# Find and stop conflicting service
lsof -i :8080
kill -9 <PID>

# Or change ports in docker-compose
```

### Kubernetes Issues

#### "Cannot connect to cluster"
```bash
# Check if cluster exists
k3d cluster list

# Recreate if needed
make local-destroy
make k8s-full
```

#### "Pods not starting"
```bash
# Check pod status
kubectl get pods -A
kubectl describe pod <pod-name>

# Check events
kubectl get events --sort-by='.lastTimestamp'
```

#### "HPA not scaling"
```bash
# Check metrics-server
kubectl get deployment metrics-server -n kube-system
kubectl top pods

# If missing, reinstall
kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml
kubectl patch deployment metrics-server -n kube-system --type='json' \
  -p='[{"op": "add", "path": "/spec/template/spec/containers/0/args/-", "value": "--kubelet-insecure-tls"}]'
```

#### "Port-forwards not working"
```bash
# Restart port-forwards
make k8s-port-forward-stop
make k8s-port-forward

# Or manually
kubectl port-forward svc/temp-proxy-api 8081:80 &
kubectl port-forward svc/grafana 3000:3000 -n monitoring &
```

### Application Issues

#### "Rate limited (429)"
The API has per-IP rate limiting. For testing:
```bash
# Check current limit
curl http://localhost:8080/actuator/metrics/bucket4j.consumed

# Increase limit in config or use high-cache load tests
make load-test-stress-cached
```

#### "Upstream timeout (504)"
Open-Meteo has rate limits. Circuit breaker will protect:
```bash
# Check circuit breaker state
curl http://localhost:8080/actuator/health | jq .components.circuitBreakers

# Use cached load tests to avoid upstream
K6_CACHE_MODE=high make load-test
```

### Fallback Options

| Problem | Fallback Command |
|---------|-----------------|
| Loki driver issues | `make stack-up-no-loki` |
| K8s cluster issues | `make stack-up` (use Docker) |
| Port conflicts | Edit `docker-compose.*.yml` |
| Build fails | `./gradlew clean build` |

## Tests

The project includes integration tests:

- **API Tests**: Valid/invalid coordinates, error responses
- **Cache Tests**: Cache hit verification, grid quantization
- **Timeout Tests**: Upstream timeout handling (504)
- **Rate Limit Tests**: Request ID tracking

Run tests:
```bash
./gradlew test
```

## License

MIT
