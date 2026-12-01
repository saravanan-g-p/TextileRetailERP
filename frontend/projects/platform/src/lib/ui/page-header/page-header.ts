import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Page title, optional subtitle, and projected actions on the right. */
@Component({
  selector: 'tre-page-header',
  templateUrl: './page-header.html',
  styleUrl: './page-header.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PageHeader {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
}
