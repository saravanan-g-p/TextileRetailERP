import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiError, ErrorBanner, LocationsService, Page, PageHeader, StatusBadge, TreDatePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { Grn, PurchaseApi } from '../../api/purchase-api';

/** Goods receipts (GRN) with their stock posting and QC state. New receipts start from an approved purchase order. */
@Component({
  selector: 'purchase-receipts-page',
  imports: [FormsModule, ErrorBanner, PageHeader, StatusBadge, TreDatePipe],
  templateUrl: './receipts-page.html',
  styleUrl: './receipts-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReceiptsPage implements OnInit {
  private readonly api = inject(PurchaseApi);
  private readonly router = inject(Router);
  protected readonly locations = inject(LocationsService);
  protected locationId: number | null = null;
  protected qcStatus = '';
  protected stockStatus = '';
  protected readonly page = signal<Page<Grn> | null>(null);
  protected readonly error = signal<ApiError | null>(null);

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.grns({
        locationId: this.locationId, qcStatus: this.qcStatus || null, stockStatus: this.stockStatus || null, page: p,
      })));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected open(g: Grn): void {
    void this.router.navigate(['/purchase/receipts', g.id]);
  }
}
