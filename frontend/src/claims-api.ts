export type Actor = 'maya-tan' | 'alex-lim' | 'staff-apac' | 'staff-sg';

export const people: Record<string, string> = {
  'staff-apac': 'APAC officer',
  'staff-sg': 'Singapore officer',
  'maya-tan': 'Maya Tan',
  'alex-lim': 'Alex Lim',
};
export type Status = 'SUBMITTED' | 'INFO_REQUESTED' | 'INFO_PROVIDED' | 'SETTLED' | 'REJECTED' | 'WITHDRAWN';
export type Outcome = Extract<Status, 'SETTLED' | 'REJECTED'>;

export const markets = {
  SG: { name: 'Singapore', currency: 'SGD' },
  MY: { name: 'Malaysia', currency: 'MYR' },
  AU: { name: 'Australia', currency: 'AUD' },
  HK: { name: 'Hong Kong', currency: 'HKD' },
  TH: { name: 'Thailand', currency: 'THB' },
  PH: { name: 'Philippines', currency: 'PHP' },
} as const;

export type Market = keyof typeof markets;
export type Line = 'MOTOR' | 'PROPERTY';

export interface Submission {
  market: Market;
  line: Line;
  estimatedAmount: number | null;
  description: string;
}

export type Amendment = Omit<Submission, 'market'>;

export interface Claim extends Omit<Submission, 'estimatedAmount'> {
  id: string;
  currency: string;
  status: Status;
  estimatedAmount: number;
  claimantRef: string;
  assigneeRef: string | null;
  infoRequest: string | null;
  infoResponse: string | null;
  decisionReason: string | null;
  attachmentName: string | null;
  version: number;
  updatedAt: string;
}

export interface Detail {
  claim: Claim;
  timeline: { eventId: string; version: number; eventType: string; status: Status; actorRef: string; occurredAt: string }[];
}

export interface Exposure {
  market: Market;
  currency: string;
  openCount: number;
  amount: number;
}

export interface Officer {
  ref: string;
  open: number;
  awaitingInfo: number;
  oldestOpenSubmittedAt: string | null;
  decided: number;
  settled: number;
  avgHoursToDecision: number | null;
}

export interface Workload {
  unassigned: number;
  oldestUnassignedSubmittedAt: string | null;
  officers: Officer[];
}

export class ClaimsApi {
  constructor(private readonly actor: Actor) {}

  list() { return this.read<Claim[]>('/claims'); }
  detail(id: string) { return this.read<Detail>(`/claims/${id}`); }
  exposure() { return this.read<Exposure[]>('/exposure'); }
  workload() { return this.read<Workload>('/workload'); }
  amend(id: string, input: Amendment) { return this.write<Claim>(`/claims/${id}`, input, undefined, 'PUT'); }
  withdraw(id: string) { return this.write<Claim>(`/claims/${id}/withdraw`, {}); }
  assign(id: string) { return this.write<Claim>(`/claims/${id}/assign`, {}); }
  submit(input: Submission, idempotencyKey: string) {
    return this.write<Claim>('/claims', input, idempotencyKey);
  }
  requestInfo(id: string, note: string) { return this.write<Claim>(`/claims/${id}/info-request`, { note }); }
  decide(id: string, outcome: Outcome, reason: string) {
    return this.write<Claim>(`/claims/${id}/decision`, { outcome, reason });
  }

  provideInfo(id: string, note: string, file: File | null) {
    const form = new FormData();
    form.set('note', note);
    if (file) form.set('file', file);
    return this.write<Claim>(`/claims/${id}/info-response`, form);
  }

  async attachment(id: string) {
    return (await this.request(`/claims/${id}/attachment`)).blob();
  }

  private async read<T>(path: string): Promise<T> {
    return (await this.request(path)).json();
  }

  private async write<T>(path: string, data: unknown, idempotencyKey?: string, method = 'POST'): Promise<T> {
    const headers = new Headers({ 'X-Correlation-Id': crypto.randomUUID() });
    if (idempotencyKey) headers.set('Idempotency-Key', idempotencyKey);
    if (!(data instanceof FormData)) headers.set('Content-Type', 'application/json');
    const body = data instanceof FormData ? data : JSON.stringify(data);
    return (await this.request(path, { method, headers, body })).json();
  }

  private async request(path: string, options: RequestInit = {}) {
    const headers = new Headers(options.headers);
    headers.set('X-Demo-Actor', this.actor);
    const response = await fetch(`/api${path}`, { ...options, headers, cache: 'no-store',
      signal: AbortSignal.timeout(10_000) });
    if (!response.ok) {
      const body = await response.json().catch(() => null);
      throw new Error(body?.detail ?? body?.message ?? `Request failed (${response.status}).`);
    }
    return response;
  }
}
