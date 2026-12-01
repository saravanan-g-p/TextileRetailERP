import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

/** One colour per status family across every document type, so a user learns them once. */
const TONE: Record<string, string> = {
  DRAFT: 'draft', OPEN: 'posted', PENDING: 'pending', SUBMITTED: 'pending', PENDING_APPROVAL: 'pending',
  PARTIALLY_RECEIVED: 'pending', IN_TRANSIT: 'pending', PARTIALLY_RETURNED: 'pending', QC_PENDING: 'pending',
  APPROVED: 'posted', POSTED: 'posted', ISSUED: 'posted', DISPATCHED: 'posted', ACTIVE: 'done',
  COMPLETED: 'done', RECEIVED: 'done', CLOSED: 'done', FULLY_RECEIVED: 'done', REVERSED: 'done', FULLY_REDEEMED: 'done',
  CANCELLED: 'bad', REJECTED: 'bad', VOIDED: 'bad', EXCEPTION: 'bad', EXPIRED: 'bad', FULLY_RETURNED: 'bad',
  ABANDONED: 'bad', INACTIVE: 'bad', LOCKED: 'bad', SHORT_CLOSED: 'draft', REMNANT: 'pending',
};

@Component({
  selector: 'tre-status-badge',
  templateUrl: './status-badge.html',
  styleUrl: './status-badge.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class StatusBadge {
  readonly status = input<string | null | undefined>(null);
  protected readonly cls = computed(() => 'tre-badge tre-badge--' + (TONE[this.status() ?? ''] ?? 'draft'));
  protected readonly label = computed(() => (this.status() ?? '').replaceAll('_', ' ').toLowerCase());
}
