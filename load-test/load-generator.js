/**
 * k6 Load Generator for Temperature Proxy API
 * 
 * Intelligent load generator with geographic regions simulation
 * and configurable traffic patterns.
 * 
 * Environment Variables:
 *   K6_TARGET_URL  - Base URL (default: http://localhost:8080)
 *   K6_DURATION    - Test duration (default: 60s)
 *   K6_VUS         - Virtual users / TPS (default: 10)
 *   K6_PATTERN     - Traffic pattern: steady, ramp, spike, wave (default: steady)
 *   K6_REGION      - Region: europe, americas, asia, mixed, random (default: mixed)
 *   K6_CACHE_MODE  - Cache mode: low (many locations), high (few locations for stress test)
 * 
 * Usage:
 *   k6 run load-generator.js
 *   K6_VUS=50 K6_DURATION=120s K6_REGION=europe k6 run load-generator.js
 *   
 *   # High cache hit mode - for stress testing without hitting upstream rate limits
 *   K6_VUS=50 K6_CACHE_MODE=high k6 run load-generator.js
 */

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend, Counter } from 'k6/metrics';

// Custom metrics
const errorRate = new Rate('errors');
const responseTime = new Trend('response_time');
const requestsPerRegion = new Counter('requests_per_region');
const cacheHits = new Counter('cache_hits_expected');

// Configuration from environment
const TARGET_URL = __ENV.K6_TARGET_URL || 'http://localhost:8080';
const DURATION = __ENV.K6_DURATION || '60s';
const VUS = parseInt(__ENV.K6_VUS) || 10;
const PATTERN = __ENV.K6_PATTERN || 'steady';
const REGION = __ENV.K6_REGION || 'mixed';
const CACHE_MODE = __ENV.K6_CACHE_MODE || 'low'; // 'low' = many locations, 'high' = few locations (stress test)

// Geographic regions with cities and their coordinates
const REGIONS = {
    europe: [
        { name: 'Berlin', lat: 52.52, lon: 13.41, country: 'DE' },
        { name: 'London', lat: 51.51, lon: -0.13, country: 'GB' },
        { name: 'Paris', lat: 48.86, lon: 2.35, country: 'FR' },
        { name: 'Warsaw', lat: 52.23, lon: 21.01, country: 'PL' },
        { name: 'Madrid', lat: 40.42, lon: -3.70, country: 'ES' },
        { name: 'Rome', lat: 41.90, lon: 12.50, country: 'IT' },
        { name: 'Amsterdam', lat: 52.37, lon: 4.90, country: 'NL' },
        { name: 'Stockholm', lat: 59.33, lon: 18.07, country: 'SE' },
        { name: 'Vienna', lat: 48.21, lon: 16.37, country: 'AT' },
        { name: 'Prague', lat: 50.08, lon: 14.44, country: 'CZ' },
    ],
    americas: [
        { name: 'New York', lat: 40.71, lon: -74.01, country: 'US' },
        { name: 'Los Angeles', lat: 34.05, lon: -118.24, country: 'US' },
        { name: 'Chicago', lat: 41.88, lon: -87.63, country: 'US' },
        { name: 'Toronto', lat: 43.65, lon: -79.38, country: 'CA' },
        { name: 'Mexico City', lat: 19.43, lon: -99.13, country: 'MX' },
        { name: 'Sao Paulo', lat: -23.55, lon: -46.63, country: 'BR' },
        { name: 'Buenos Aires', lat: -34.60, lon: -58.38, country: 'AR' },
        { name: 'Vancouver', lat: 49.28, lon: -123.12, country: 'CA' },
    ],
    asia: [
        { name: 'Tokyo', lat: 35.68, lon: 139.69, country: 'JP' },
        { name: 'Singapore', lat: 1.35, lon: 103.82, country: 'SG' },
        { name: 'Sydney', lat: -33.87, lon: 151.21, country: 'AU' },
        { name: 'Seoul', lat: 37.57, lon: 126.98, country: 'KR' },
        { name: 'Hong Kong', lat: 22.32, lon: 114.17, country: 'HK' },
        { name: 'Mumbai', lat: 19.08, lon: 72.88, country: 'IN' },
        { name: 'Dubai', lat: 25.20, lon: 55.27, country: 'AE' },
        { name: 'Bangkok', lat: 13.76, lon: 100.50, country: 'TH' },
    ],
};

// All cities combined for mixed mode
const ALL_CITIES = [...REGIONS.europe, ...REGIONS.americas, ...REGIONS.asia];

// High cache mode - only 5 cities for stress testing (maximizes cache hits, minimizes upstream calls)
// These locations will be cached quickly, allowing actual stress testing of the API
const HIGH_CACHE_CITIES = [
    { name: 'Berlin', lat: 52.52, lon: 13.41, country: 'DE' },
    { name: 'London', lat: 51.51, lon: -0.13, country: 'GB' },
    { name: 'Paris', lat: 48.86, lon: 2.35, country: 'FR' },
    { name: 'Tokyo', lat: 35.68, lon: 139.69, country: 'JP' },
    { name: 'New York', lat: 40.71, lon: -74.01, country: 'US' },
];

// Traffic pattern configurations
const PATTERNS = {
    steady: {
        scenarios: {
            steady_load: {
                executor: 'constant-vus',
                vus: VUS,
                duration: DURATION,
            },
        },
    },
    ramp: {
        scenarios: {
            ramp_load: {
                executor: 'ramping-vus',
                startVUs: 0,
                stages: [
                    { duration: '20%', target: VUS },      // Ramp up
                    { duration: '60%', target: VUS },      // Steady state
                    { duration: '20%', target: 0 },        // Ramp down
                ],
            },
        },
    },
    spike: {
        scenarios: {
            spike_load: {
                executor: 'ramping-vus',
                startVUs: Math.floor(VUS * 0.2),
                stages: [
                    { duration: '10%', target: Math.floor(VUS * 0.2) },  // Low baseline
                    { duration: '5%', target: VUS * 2 },                  // Spike up
                    { duration: '10%', target: VUS * 2 },                 // Spike plateau
                    { duration: '5%', target: Math.floor(VUS * 0.2) },   // Spike down
                    { duration: '70%', target: Math.floor(VUS * 0.2) },  // Recovery
                ],
            },
        },
    },
    wave: {
        scenarios: {
            wave_load: {
                executor: 'ramping-vus',
                startVUs: Math.floor(VUS * 0.5),
                stages: [
                    { duration: '15%', target: VUS },
                    { duration: '10%', target: Math.floor(VUS * 0.3) },
                    { duration: '15%', target: VUS },
                    { duration: '10%', target: Math.floor(VUS * 0.3) },
                    { duration: '15%', target: VUS },
                    { duration: '10%', target: Math.floor(VUS * 0.3) },
                    { duration: '15%', target: VUS },
                    { duration: '10%', target: 0 },
                ],
            },
        },
    },
};

// Parse duration stages (convert percentage to actual duration)
function parsePatternStages(pattern) {
    const config = JSON.parse(JSON.stringify(PATTERNS[pattern] || PATTERNS.steady));
    const totalDuration = parseDuration(DURATION);
    
    if (config.scenarios) {
        Object.values(config.scenarios).forEach(scenario => {
            if (scenario.stages) {
                scenario.stages = scenario.stages.map(stage => ({
                    duration: calculateStageDuration(stage.duration, totalDuration),
                    target: stage.target,
                }));
            }
            if (scenario.duration) {
                scenario.duration = DURATION;
            }
        });
    }
    
    return config;
}

// Parse duration string to seconds
function parseDuration(duration) {
    const match = duration.match(/^(\d+)(s|m|h)?$/);
    if (!match) return 60;
    
    const value = parseInt(match[1]);
    const unit = match[2] || 's';
    
    switch (unit) {
        case 'h': return value * 3600;
        case 'm': return value * 60;
        default: return value;
    }
}

// Calculate stage duration from percentage
function calculateStageDuration(stageDuration, totalSeconds) {
    if (typeof stageDuration === 'string' && stageDuration.endsWith('%')) {
        const percentage = parseInt(stageDuration) / 100;
        const seconds = Math.max(1, Math.floor(totalSeconds * percentage));
        return `${seconds}s`;
    }
    return stageDuration;
}

// Export k6 options
export const options = parsePatternStages(PATTERN);

// Add thresholds
options.thresholds = {
    http_req_duration: ['p(95)<500', 'p(99)<1000'],
    errors: ['rate<0.1'],
    http_req_failed: ['rate<0.1'],
};

// Helper to get random location based on region setting and cache mode
function getRandomLocation() {
    // In high cache mode, use only 5 fixed locations for maximum cache hits
    if (CACHE_MODE === 'high') {
        return HIGH_CACHE_CITIES[Math.floor(Math.random() * HIGH_CACHE_CITIES.length)];
    }
    
    let cities;
    
    switch (REGION) {
        case 'europe':
            cities = REGIONS.europe;
            break;
        case 'americas':
            cities = REGIONS.americas;
            break;
        case 'asia':
            cities = REGIONS.asia;
            break;
        case 'random':
            // Generate completely random coordinates
            return {
                name: 'Random',
                lat: (Math.random() * 180 - 90).toFixed(4),
                lon: (Math.random() * 360 - 180).toFixed(4),
                country: 'XX',
            };
        case 'mixed':
        default:
            cities = ALL_CITIES;
    }
    
    return cities[Math.floor(Math.random() * cities.length)];
}

// Add small variation to coordinates (simulate nearby users)
// In high cache mode, no jitter to ensure cache hits
function addCoordinateJitter(coord, jitter = 0.05) {
    // No jitter in high cache mode - we want exact matches for cache hits
    if (CACHE_MODE === 'high') {
        return parseFloat(coord).toFixed(2); // Match grid precision
    }
    const variation = (Math.random() - 0.5) * 2 * jitter;
    return (parseFloat(coord) + variation).toFixed(4);
}

// Main test function
export default function() {
    const location = getRandomLocation();
    
    // Add small jitter to simulate different users in same city
    const lat = addCoordinateJitter(location.lat);
    const lon = addCoordinateJitter(location.lon);
    
    const url = `${TARGET_URL}/api/v1/temperature?lat=${lat}&lon=${lon}`;
    
    const startTime = Date.now();
    const response = http.get(url, {
        headers: {
            'Accept': 'application/json',
            'X-Region': location.country,
            'X-City': location.name,
        },
        tags: {
            region: REGION,
            city: location.name,
            country: location.country,
        },
    });
    const duration = Date.now() - startTime;
    
    // Record metrics
    responseTime.add(duration);
    requestsPerRegion.add(1, { region: location.country });
    
    // Check response
    const success = check(response, {
        'status is 200': (r) => r.status === 200,
        'response time < 500ms': (r) => r.timings.duration < 500,
        'has temperature': (r) => {
            try {
                const body = JSON.parse(r.body);
                return body.current && body.current.temperatureC !== undefined;
            } catch {
                return false;
            }
        },
        'has location': (r) => {
            try {
                const body = JSON.parse(r.body);
                return body.location && body.location.lat !== undefined;
            } catch {
                return false;
            }
        },
    });
    
    errorRate.add(!success);
    
    // Small random sleep to simulate realistic user behavior
    sleep(Math.random() * 0.5 + 0.1);
}

// Setup function - runs once before test
export function setup() {
    console.log('═══════════════════════════════════════════════════════════');
    console.log('  Temperature Proxy API - Load Test');
    console.log('═══════════════════════════════════════════════════════════');
    console.log(`  Target URL:  ${TARGET_URL}`);
    console.log(`  Duration:    ${DURATION}`);
    console.log(`  VUs:         ${VUS}`);
    console.log(`  Pattern:     ${PATTERN}`);
    console.log(`  Region:      ${REGION}`);
    console.log(`  Cache Mode:  ${CACHE_MODE} ${CACHE_MODE === 'high' ? '(5 locations, stress test)' : '(many locations)'}`);
    console.log('═══════════════════════════════════════════════════════════');
    
    // Verify target is reachable
    const healthCheck = http.get(`${TARGET_URL}/actuator/health`);
    if (healthCheck.status !== 200) {
        console.error(`WARNING: Health check failed with status ${healthCheck.status}`);
    } else {
        console.log('  Health check: OK');
    }
    
    if (CACHE_MODE === 'high') {
        console.log('  [HIGH CACHE] Using only 5 fixed locations');
        console.log('     First requests will warm up cache, then ~100% cache hits');
        console.log('     This mode is for stress testing API without hitting upstream limits');
    }
    console.log('═══════════════════════════════════════════════════════════');
    
    return {
        startTime: new Date().toISOString(),
    };
}

// Teardown function - runs once after test
export function teardown(data) {
    console.log('═══════════════════════════════════════════════════════════');
    console.log('  Load Test Complete');
    console.log(`  Started:  ${data.startTime}`);
    console.log(`  Finished: ${new Date().toISOString()}`);
    console.log('═══════════════════════════════════════════════════════════');
}

// Handle summary
export function handleSummary(data) {
    const summary = {
        timestamp: new Date().toISOString(),
        config: {
            target: TARGET_URL,
            duration: DURATION,
            vus: VUS,
            pattern: PATTERN,
            region: REGION,
        },
        metrics: {
            requests: data.metrics.http_reqs?.values?.count || 0,
            failed: data.metrics.http_req_failed?.values?.rate || 0,
            duration_avg: data.metrics.http_req_duration?.values?.avg || 0,
            duration_p95: data.metrics.http_req_duration?.values['p(95)'] || 0,
            duration_p99: data.metrics.http_req_duration?.values['p(99)'] || 0,
        },
    };
    
    return {
        'stdout': textSummary(data, { indent: '  ', enableColors: true }),
        'load-test/results/summary.json': JSON.stringify(summary, null, 2),
    };
}

// Text summary helper
function textSummary(data, opts) {
    const lines = [];
    lines.push('\n');
    lines.push('╔══════════════════════════════════════════════════════════╗');
    lines.push('║              LOAD TEST SUMMARY                           ║');
    lines.push('╠══════════════════════════════════════════════════════════╣');
    
    const metrics = data.metrics;
    
    if (metrics.http_reqs) {
        lines.push(`║  Total Requests:     ${String(metrics.http_reqs.values.count).padStart(10)}              ║`);
        lines.push(`║  Requests/sec:       ${String(metrics.http_reqs.values.rate.toFixed(2)).padStart(10)}              ║`);
    }
    
    if (metrics.http_req_duration) {
        lines.push('╠══════════════════════════════════════════════════════════╣');
        lines.push(`║  Response Time (avg):   ${String(metrics.http_req_duration.values.avg.toFixed(2) + 'ms').padStart(10)}           ║`);
        lines.push(`║  Response Time (p95):   ${String(metrics.http_req_duration.values['p(95)'].toFixed(2) + 'ms').padStart(10)}           ║`);
        lines.push(`║  Response Time (p99):   ${String(metrics.http_req_duration.values['p(99)'].toFixed(2) + 'ms').padStart(10)}           ║`);
    }
    
    if (metrics.http_req_failed) {
        lines.push('╠══════════════════════════════════════════════════════════╣');
        const failRate = (metrics.http_req_failed.values.rate * 100).toFixed(2);
        lines.push(`║  Error Rate:         ${String(failRate + '%').padStart(10)}              ║`);
    }
    
    lines.push('╚══════════════════════════════════════════════════════════╝');
    lines.push('\n');
    
    return lines.join('\n');
}
