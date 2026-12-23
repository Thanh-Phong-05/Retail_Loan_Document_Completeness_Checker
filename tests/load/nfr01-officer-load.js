import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';
import encoding from 'k6/encoding';

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8090').replace(/\/$/, '');
const LIST_PATH = __ENV.LIST_PATH || '/api/v1/dossiers';
const DURATION = __ENV.DURATION || '2m';
const VUS = Number(__ENV.VUS || 5);

const OFFICER_USERS = (__ENV.OFFICER_USERS || '')
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean);

if (OFFICER_USERS.length === 0) {
    throw new Error('Set OFFICER_USERS=user:password');
}

const businessApiErrors = new Rate('business_api_errors');
const listLatency = new Trend('dossier_list_latency', true);
const detailLatency = new Trend('dossier_detail_latency', true);

export const options = {
    scenarios: {
        officer_sessions: {
            executor: 'constant-vus',
            vus: VUS,
            duration: DURATION,
            gracefulStop: '30s',
        },
    },
    thresholds: {
        http_req_failed: ['rate<0.01'],
        business_api_errors: ['rate<0.01'],
        dossier_list_latency: ['p(95)<2000'],
        dossier_detail_latency: ['p(95)<2000'],
    },
};

function getHeaders(vuNumber) {
    const credentials = OFFICER_USERS[(vuNumber - 1) % OFFICER_USERS.length];
    const separator = credentials.indexOf(':');

    if (separator < 1) {
        throw new Error('Credential format must be username:password');
    }

    const username = credentials.slice(0, separator);
    const password = credentials.slice(separator + 1);

    return {
        Authorization: `Basic ${encoding.b64encode(`${username}:${password}`)}`,
        Accept: 'application/json',
    };
}

function getDossiers(response) {
    try {
        const body = response.json();

        if (Array.isArray(body)) return body;
        if (Array.isArray(body.content)) return body.content;
        if (Array.isArray(body.data)) return body.data;
        if (Array.isArray(body.items)) return body.items;

        return [];
    } catch (_) {
        return [];
    }
}

function getApplicationId(dossier) {
    return dossier.applicationId || dossier.id || null;
}

export default function () {
    const startedAt = Date.now();
    const headers = getHeaders(__VU);

    // 1. Open dossier list
    const listResponse = http.get(`${BASE_URL}${LIST_PATH}`, {
        headers,
        tags: { endpoint: 'list' },
        timeout: '30s',
    });

    listLatency.add(listResponse.timings.duration);

    const dossiers = getDossiers(listResponse);

    const listOk = check(listResponse, {
        'list: HTTP 200': (r) => r.status === 200,
        'list: contains dossier array': () => dossiers.length > 0,
    });

    if (!listOk) {
        businessApiErrors.add(true);
        sleep(Math.max(0, 10 - (Date.now() - startedAt) / 1000));
        return;
    }

    // 2. Select a dossier and open its detail
    const selected = dossiers[(__ITER + __VU - 1) % dossiers.length];
    const applicationId = getApplicationId(selected);

    if (!applicationId) {
        businessApiErrors.add(true);
        sleep(Math.max(0, 10 - (Date.now() - startedAt) / 1000));
        return;
    }

    const detailResponse = http.get(
        `${BASE_URL}${LIST_PATH}/${encodeURIComponent(applicationId)}`,
        {
            headers,
            tags: { endpoint: 'detail' },
            timeout: '30s',
        }
    );

    detailLatency.add(detailResponse.timings.duration);

    const detailOk = check(detailResponse, {
        'detail: HTTP 200': (r) => r.status === 200,
    });

    businessApiErrors.add(!detailOk);

    // Each officer session starts another cycle at least 10 seconds later.
    sleep(Math.max(0, 10 - (Date.now() - startedAt) / 1000));
}

export function handleSummary(data) {
    return {
        'reports/nfr01-summary.json': JSON.stringify(data, null, 2),
    };
}
