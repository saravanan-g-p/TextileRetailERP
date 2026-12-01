import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { InrPipe, QtyPipe, TreDateTimePipe } from '@tre/platform';
import { InvoiceDetail } from '../../api/models';

/**
 * Tax invoice receipt for an 80 mm thermal printer (browser print). Shows what BR-DOC requires the invoice to carry as
 * built so far: seller GSTIN, number and date, lines with HSN, taxable value and GST by rate, payments. The final
 * receipt layout must be checked by the CA before go-live (see docs/STATUS.md).
 */
@Component({
  selector: 'pos-receipt',
  imports: [InrPipe, QtyPipe, TreDateTimePipe],
  templateUrl: './receipt.html',
  styleUrl: './receipt.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Receipt {
  readonly detail = input.required<InvoiceDetail>();
}
