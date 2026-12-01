import { Pipe, PipeTransform } from '@angular/core';
import { formatDate, formatDateTime } from './dates';
import { formatInr, formatQty } from './money';

@Pipe({ name: 'inr' })
export class InrPipe implements PipeTransform {
  transform(value: number | string | null | undefined): string {
    return formatInr(value);
  }
}

@Pipe({ name: 'qty' })
export class QtyPipe implements PipeTransform {
  transform(value: number | string | null | undefined): string {
    return formatQty(value);
  }
}

@Pipe({ name: 'treDate' })
export class TreDatePipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    return formatDate(value);
  }
}

@Pipe({ name: 'treDateTime' })
export class TreDateTimePipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    return formatDateTime(value);
  }
}
