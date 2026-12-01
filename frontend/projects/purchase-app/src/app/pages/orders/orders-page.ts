import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { ApiError, ErrorBanner, IfPermissionDirective, InrPipe, LocationsService, Page, PageHeader, StatusBadge, TreDatePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PurchaseApi, PurchaseOrder } from '../../api/purchase-api';

@Component({
  selector: 'purchase-orders-page',
  imports: [FormsModule, RouterLink, ErrorBanner, IfPermissionDirective, InrPipe, PageHeader, StatusBadge, TreDatePipe],
  templateUrl: './orders-page.html',
  styleUrl: './orders-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OrdersPage implements OnInit {
  private readonly api = inject(PurchaseApi);
  private readonly router = inject(Router);
  protected readonly locations = inject(LocationsService);

  protected status = '';
  protected shipTo: number | null = null;
  protected readonly page = signal<Page<PurchaseOrder> | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly statuses = ['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'REJECTED', 'CANCELLED', 'SHORT_CLOSED'];

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.orders({ status: this.status || null, shipToLocationId: this.shipTo, page: p })));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected open(o: PurchaseOrder): void {
    void this.router.navigate(['/purchase/orders', o.id]);
  }

  protected label(s: string): string {
    return s.replaceAll('_', ' ').toLowerCase();
  }
}
