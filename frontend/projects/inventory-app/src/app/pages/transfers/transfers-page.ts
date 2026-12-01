import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import {
  ApiError, CatalogLookupService, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, ItemRef, LocationsService, Page, PageHeader,
  QtyPipe, SessionService, StatusBadge, ToastService, TreDatePipe, TreDateTimePipe,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { Discrepancy, InventoryApi, TransferOrder, TransferRequest } from '../../api/inventory-api';

type Tab = 'requests' | 'orders' | 'discrepancies';
interface RequestLine { item: ItemRef; quantity: number | null }

/**
 * Stock movement between locations: a branch requests, the supplying location approves (which creates a transfer
 * order), dispatches against it with a delivery challan, and the receiver confirms what arrived. Short, damaged and
 * excess quantities become discrepancies to resolve.
 */
@Component({
  selector: 'inventory-transfers-page',
  imports: [FormsModule, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, PageHeader, QtyPipe, StatusBadge, TreDatePipe, TreDateTimePipe],
  templateUrl: './transfers-page.html',
  styleUrl: './transfers-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransfersPage implements OnInit {
  private readonly api = inject(InventoryApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);
  protected readonly session = inject(SessionService);

  protected readonly tab = signal<Tab>('requests');
  protected status = '';
  protected readonly requests = signal<Page<TransferRequest> | null>(null);
  protected readonly orders = signal<Page<TransferOrder> | null>(null);
  protected readonly discrepancies = signal<Discrepancy[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);

  // new request
  protected readonly creating = signal(false);
  protected requestingLocationId: number | null = null;
  protected supplyingLocationId: number | null = null;
  protected requiredByDate = '';
  protected remarks = '';
  protected readonly newLines = signal<RequestLine[]>([]);
  protected readonly stockLocations = computed(() => this.locations.all().filter((l) => l.locationType !== 'HEAD_OFFICE' && l.status === 'ACTIVE'));

  // resolving a discrepancy
  protected readonly resolving = signal<Discrepancy | null>(null);
  protected resolution = '';
  protected resolutionNote = '';
  protected readonly resolutions = ['FOUND_AT_SOURCE', 'FOUND_AT_DESTINATION', 'WRITTEN_OFF', 'CARRIER_CLAIM', 'ACCEPTED'];

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    this.requestingLocationId = this.session.currentLocationId();
    void this.load(0);
  }

  protected switch(t: Tab): void {
    this.tab.set(t);
    this.status = '';
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    this.error.set(null);
    try {
      switch (this.tab()) {
        case 'requests':
          this.requests.set(await firstValueFrom(this.api.requests({ status: this.status || null, page: p })));
          break;
        case 'orders':
          this.orders.set(await firstValueFrom(this.api.orders({ status: this.status || null, page: p })));
          break;
        case 'discrepancies': {
          const list = await firstValueFrom(this.api.discrepancies(this.status || null, null));
          await this.catalog.ensure(list.map((d) => d.variantId));
          this.discrepancies.set(list);
          break;
        }
      }
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected openRequest(r: TransferRequest): void {
    void this.router.navigate(['/inventory/transfers/requests', r.id]);
  }

  protected openOrder(o: TransferOrder): void {
    void this.router.navigate(['/inventory/transfers/orders', o.id]);
  }

  protected addLine(item: ItemRef): void {
    if (!this.newLines().some((l) => l.item.variantId === item.variantId)) {
      this.newLines.update((ls) => [...ls, { item, quantity: null }]);
    }
  }

  protected removeLine(i: number): void {
    this.newLines.update((ls) => ls.filter((_, j) => j !== i));
  }

  protected requestReady(): boolean {
    return !!this.requestingLocationId && this.newLines().length > 0 && this.newLines().every((l) => (l.quantity ?? 0) > 0);
  }

  protected async createRequest(): Promise<void> {
    if (!this.requestReady() || this.busy()) {
      return;
    }
    this.busy.set(true);
    try {
      const d = await firstValueFrom(this.api.createRequest({
        requestingLocationId: this.requestingLocationId!, supplyingLocationId: this.supplyingLocationId,
        requiredByDate: this.requiredByDate || null, remarks: this.remarks.trim() || null,
        lines: this.newLines().map((l) => ({ variantId: l.item.variantId, quantity: l.quantity!, remarks: null })),
      }));
      this.toast.success(`Request ${d.request.requestNumber} sent to ${this.locations.label(d.request.supplyingLocationId)}.`);
      this.newLines.set([]);
      this.remarks = '';
      this.creating.set(false);
      await this.load(0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected startResolve(d: Discrepancy): void {
    this.resolving.set(d);
    this.resolution = '';
    this.resolutionNote = '';
  }

  protected async resolve(): Promise<void> {
    const d = this.resolving();
    if (!d || !this.resolution || !this.resolutionNote.trim()) {
      return;
    }
    try {
      await firstValueFrom(this.api.resolve(d.id, d.version, this.resolution, this.resolutionNote.trim()));
      this.toast.success('Discrepancy resolved.');
      this.resolving.set(null);
      await this.load(0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected words(s: string): string {
    return s.replaceAll('_', ' ').toLowerCase();
  }
}
