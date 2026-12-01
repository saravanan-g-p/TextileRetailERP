import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError } from '../../api/api-error';
import { CatalogLookupService, ItemRef } from '../../reference/catalog-lookup.service';

/** Scan or type a barcode / SKU and press Enter; emits the item. Used by purchase orders, transfers and adjustments. */
@Component({
  selector: 'tre-item-picker',
  imports: [FormsModule],
  templateUrl: './item-picker.html',
  styleUrl: './item-picker.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ItemPicker {
  private readonly catalog = inject(CatalogLookupService);
  readonly label = input('Add item');
  readonly picked = output<ItemRef>();
  protected code = '';
  protected readonly busy = signal(false);
  protected readonly message = signal<string | null>(null);

  protected async find(): Promise<void> {
    const code = this.code.trim();
    if (!code || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    try {
      const item = await this.catalog.lookup(code);
      if (!item.active) {
        this.message.set(`${item.skuCode} is not active.`);
        return;
      }
      this.picked.emit(item);
      this.code = '';
    } catch (e) {
      this.message.set(ApiError.from(e).detail);
    } finally {
      this.busy.set(false);
    }
  }
}
