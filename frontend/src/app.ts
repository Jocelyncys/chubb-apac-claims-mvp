import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Actor, Amendment, Claim, ClaimsApi, Detail, Exposure, Market, Outcome, Status, Submission, Workload, markets, people } from './claims-api';

const labels: Record<Status, string> = {
  SUBMITTED: 'Submitted',
  INFO_REQUESTED: 'Information requested',
  INFO_PROVIDED: 'Information received',
  SETTLED: 'Settled',
  REJECTED: 'Rejected',
  WITHDRAWN: 'Withdrawn',
};

const closed: Status[] = ['SETTLED', 'REJECTED', 'WITHDRAWN'];
const isOpen = (claim: Claim) => !closed.includes(claim.status);

@Component({
  selector: 'claims-app',
  imports: [FormsModule, DatePipe, DecimalPipe],
  templateUrl: './app.html',
})
export class App {
  readonly actor = signal<Actor>('staff-apac');
  readonly staff = computed(() => this.actor().startsWith('staff-'));
  readonly claims = signal<Claim[]>([]);
  readonly exposure = signal<Exposure[]>([]);
  readonly workload = signal<Workload | null>(null);
  readonly detail = signal<Detail | null>(null);
  readonly selected = signal<string | null>(null);
  readonly filter = signal<'ALL' | 'OPEN' | 'UNASSIGNED' | 'MINE' | 'CLOSED'>('ALL');
  readonly busy = signal(false);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly connectionError = signal('');
  readonly notice = signal('');
  readonly showForm = signal(false);
  readonly editing = signal(false);

  readonly marketCodes = Object.keys(markets) as Market[];
  readonly markets = markets;
  readonly labels = labels;
  readonly people = people;
  readonly openCount = computed(() => this.claims().filter(isOpen).length);
  readonly assignedCount = computed(() => this.claims()
    .filter(claim => isOpen(claim) && claim.assigneeRef === this.actor()).length);
  readonly visibleClaims = computed(() => this.claims().filter(claim => {
    const filter = this.filter();
    switch (filter) {
      case 'ALL': return true;
      case 'OPEN': return isOpen(claim);
      case 'UNASSIGNED': return isOpen(claim) && claim.assigneeRef === null;
      case 'MINE': return isOpen(claim) && claim.assigneeRef === this.actor();
      case 'CLOSED': return !isOpen(claim);
    }
  }));
  readonly timelinePending = computed(() => {
    const detail = this.detail();
    return detail !== null && detail.timeline.length < detail.claim.version;
  });

  draft: Submission = { market: 'SG', line: 'MOTOR', estimatedAmount: null, description: '' };
  private pendingSubmission: { payload: string; key: string } | null = null;
  note = '';
  file: File | null = null;
  staffAction: 'INFO' | Outcome = 'INFO';
  amendment: Amendment = { line: 'MOTOR', estimatedAmount: null, description: '' };

  private sequence = 0;
  private refreshing = false;

  constructor() {
    void this.refresh();
    const timer = window.setInterval(() => {
      if (!this.busy() && !this.refreshing) void this.refresh();
    }, 3000);
    inject(DestroyRef).onDestroy(() => window.clearInterval(timer));
  }

  switchActor(actor: Actor) {
    if (actor === this.actor() || this.busy()) return;
    this.actor.set(actor);
    this.claims.set([]);
    this.exposure.set([]);
    this.workload.set(null);
    this.selected.set(null);
    this.detail.set(null);
    this.filter.set('ALL');
    this.loading.set(true);
    this.connectionError.set('');
    this.showForm.set(false);
    this.draft = { market: 'SG', line: 'MOTOR', estimatedAmount: null, description: '' };
    this.pendingSubmission = null;
    this.resetAction();
    void this.refresh();
  }

  select(id: string) {
    if (this.busy() || this.selected() === id) return;
    this.selected.set(id);
    this.detail.set(null);
    this.resetAction();
    void this.refresh(id);
  }

  async refresh(preferred = this.selected()) {
    const sequence = ++this.sequence;
    const api = new ClaimsApi(this.actor());
    this.refreshing = true;
    try {
      const staff = this.staff();
      const [claims, exposure, workload] = await Promise.all([
        api.list(), staff ? api.exposure() : [], staff ? api.workload() : null]);
      if (sequence !== this.sequence) return;
      this.claims.set(claims);
      this.exposure.set(exposure);
      this.workload.set(workload);
      const id = claims.some(claim => claim.id === preferred) ? preferred : claims[0]?.id ?? null;
      this.selected.set(id);
      const detail = id ? await api.detail(id) : null;
      if (sequence !== this.sequence) return;
      this.detail.set(detail);
      this.connectionError.set('');
    } catch (error) {
      if (sequence === this.sequence) this.connectionError.set(this.message(error));
    } finally {
      if (sequence === this.sequence) {
        this.refreshing = false;
        this.loading.set(false);
      }
    }
  }

  async submit() {
    if (this.busy()) return;
    const input = { ...this.draft, description: this.draft.description.trim() };
    const payload = JSON.stringify(input);
    if (this.pendingSubmission?.payload !== payload) {
      this.pendingSubmission = { payload, key: crypto.randomUUID() };
    }
    const { key } = this.pendingSubmission;
    await this.mutate(api => api.submit(input, key), 'Claim submitted.', () => {
      this.pendingSubmission = null;
      this.draft = { ...this.draft, estimatedAmount: null, description: '' };
      this.showForm.set(false);
      this.filter.set('ALL');
    });
  }

  isOpen(claim: Claim) {
    return isOpen(claim);
  }

  // Mirrors the server rule; the API still enforces it with 409.
  changeable(claim: Claim) {
    return !this.staff() && claim.status === 'SUBMITTED' && claim.assigneeRef === null;
  }

  startEdit(claim: Claim) {
    this.amendment = { line: claim.line, estimatedAmount: claim.estimatedAmount, description: claim.description };
    this.editing.set(true);
  }

  saveEdit(id: string) {
    const input = { ...this.amendment, description: this.amendment.description.trim() };
    return this.mutate(api => api.amend(id, input), 'Claim updated.', () => this.editing.set(false));
  }

  withdraw(id: string) {
    if (!window.confirm('Withdraw this claim? It will be closed and cannot be reopened.')) return;
    return this.mutate(api => api.withdraw(id), 'Claim withdrawn.');
  }

  timelineLabel(event: Detail['timeline'][number]) {
    switch (event.eventType) {
      case 'claim.assigned': return 'Picked up by ' + this.name(event.actorRef);
      case 'claim.amended': return 'Details updated by claimant';
      default: return labels[event.status];
    }
  }

  pickUp(id: string) {
    return this.mutate(api => api.assign(id), 'Claim picked up.');
  }

  respond(id: string) {
    return this.mutate(api => api.provideInfo(id, this.note, this.file), 'Information sent.');
  }

  review(id: string) {
    const action = this.staffAction;
    if (action === 'INFO') {
      return this.mutate(api => api.requestInfo(id, this.note), 'Information requested.');
    }
    return this.mutate(api => api.decide(id, action, this.note), `Claim ${action.toLowerCase()}.`);
  }

  chooseFile(event: Event) {
    this.file = (event.target as HTMLInputElement).files?.item(0) ?? null;
  }

  async download(claim: Claim) {
    this.error.set('');
    try {
      const blob = await new ClaimsApi(this.actor()).attachment(claim.id);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = claim.attachmentName ?? 'attachment';
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) {
      this.error.set(this.message(error));
    }
  }

  name(ref: string | null) {
    return ref === null ? 'Unassigned' : people[ref] ?? ref;
  }

  ref(id: string) {
    return id.slice(0, 8).toUpperCase();
  }

  private async mutate(command: (api: ClaimsApi) => Promise<Claim>, message: string, onSuccess?: () => void) {
    if (this.busy()) return;
    ++this.sequence;
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const claim = await command(new ClaimsApi(this.actor()));
      this.resetAction();
      this.notice.set(message);
      onSuccess?.();
      await this.refresh(claim.id);
    } catch (error) {
      this.error.set(this.message(error));
      await this.refresh();
    } finally {
      this.busy.set(false);
    }
  }

  private resetAction() {
    this.note = '';
    this.file = null;
    this.staffAction = 'INFO';
    this.editing.set(false);
    this.error.set('');
    this.notice.set('');
  }

  private message(error: unknown) {
    return error instanceof Error ? error.message : 'The request could not be completed.';
  }
}
