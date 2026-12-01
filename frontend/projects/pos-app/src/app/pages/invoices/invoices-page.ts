import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiError, Column, DataTable, ErrorBanner, Page, PageHeader, SessionService, todayInKolkata } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { Invoice } from '../../api/models';

@Component({
  selector: 'pos-invoices-page',
  imports: [FormsModule, DataTable, ErrorBanner, PageHeader],
  templateUrl: './invoices-page.html',
  styleUrl: './invoices-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class InvoicesPage {
  private readonly api = inject(PosApi);
  private readonly session = inject(SessionService);
  private readonly router = inject(Router);

  protected from = todayInKolkata();
  protected to = todayInKolkata();
  protected readonly page = signal<Page<Invoice> | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly columns: Column<Invoice>[] = [
    { key: 'invoiceNumber', label: 'Invoice', type: 'mono' },
    { key: 'invoicedAt', label: 'Time', type: 'datetime' },
    { key: 'invoiceType', label: 'Type' },
    { key: 'customerName', label: 'Customer' },
    { key: 'netTotal', label: 'Total', type: 'money' },
    { key: 'status', label: 'Status', type: 'status' },
    { key: 'stockStatus', label: 'Stock', type: 'status' },
  ];

  constructor() {
    effect(() => {
      if (this.session.currentLocationId() !== null) {
        void this.load(0);
      }
    });
  }

  protected async load(page: number): Promise<void> {
    this.loading.set(true);
    this.error.set(null);
    try {
      this.page.set(await firstValueFrom(this.api.invoices({ locationId: this.session.currentLocationId(), from: this.from, to: this.to, page, size: 50 })));
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.loading.set(false);
    }
  }

  protected open(i: Invoice): void {
    void this.router.navigate(['/pos/invoices', i.id]);
  }
}
