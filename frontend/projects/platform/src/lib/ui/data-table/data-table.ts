import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { StatusBadge } from '../status-badge/status-badge';
import { formatDate, formatDateTime } from '../../utils/dates';
import { formatInr, formatQty } from '../../utils/money';

export type ColumnType = 'text' | 'money' | 'qty' | 'date' | 'datetime' | 'status' | 'mono' | 'bool';

export interface Column<T> {
  /** Property name, or a function for derived values. */
  key: keyof T & string;
  label: string;
  type?: ColumnType;
  value?: (row: T) => unknown;
}

/**
 * Back-office list table: typed columns (money and quantities right-aligned in tabular figures, statuses as badges),
 * sticky header, row click, server-side paging controls. Sorting and filtering are done by the API.
 */
@Component({
  selector: 'tre-data-table',
  imports: [StatusBadge],
  templateUrl: './data-table.html',
  styleUrl: './data-table.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DataTable<T extends object> {
  readonly columns = input.required<Column<T>[]>();
  readonly rows = input.required<T[]>();
  readonly loading = input(false);
  readonly emptyText = input('Nothing to show.');
  readonly page = input<number | null>(null);
  readonly totalPages = input<number | null>(null);
  readonly totalElements = input<number | null>(null);
  readonly clickable = input(false);
  readonly rowClick = output<T>();
  readonly pageChange = output<number>();

  protected readonly hasPaging = computed(() => this.page() !== null && (this.totalPages() ?? 0) > 1);

  protected raw(row: T, c: Column<T>): unknown {
    return c.value ? c.value(row) : (row as Record<string, unknown>)[c.key];
  }

  protected text(row: T, c: Column<T>): string {
    const v = this.raw(row, c);
    switch (c.type) {
      case 'money':
        return formatInr(v as number);
      case 'qty':
        return formatQty(v as number);
      case 'date':
        return formatDate(v as string);
      case 'datetime':
        return formatDateTime(v as string);
      case 'bool':
        return v ? 'Yes' : 'No';
      default:
        return v === null || v === undefined ? '' : String(v);
    }
  }

  protected numeric(c: Column<T>): boolean {
    return c.type === 'money' || c.type === 'qty';
  }

  protected status(row: T, c: Column<T>): string | null {
    const v = this.raw(row, c);
    return v === null || v === undefined ? null : String(v);
  }
}
