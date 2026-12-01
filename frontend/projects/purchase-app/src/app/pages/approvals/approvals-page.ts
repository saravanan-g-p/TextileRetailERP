import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { ApiError, ErrorBanner, InrPipe, PageHeader, TreDateTimePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { InboxItem, PurchaseApi } from '../../api/purchase-api';

/** Orders waiting for approval. canApprove says whether the user's band covers the amount; others are shown for visibility. */
@Component({
  selector: 'purchase-approvals-page',
  imports: [ErrorBanner, InrPipe, PageHeader, TreDateTimePipe],
  templateUrl: './approvals-page.html',
  styleUrl: './approvals-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ApprovalsPage implements OnInit {
  private readonly api = inject(PurchaseApi);
  private readonly router = inject(Router);
  protected readonly items = signal<InboxItem[] | null>(null);
  protected readonly error = signal<ApiError | null>(null);

  async ngOnInit(): Promise<void> {
    try {
      this.items.set(await firstValueFrom(this.api.inbox()));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected open(i: InboxItem): void {
    void this.router.navigate(['/purchase/orders', i.purchaseOrderId]);
  }
}
