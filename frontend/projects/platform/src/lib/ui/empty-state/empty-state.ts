import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'tre-empty-state',
  templateUrl: './empty-state.html',
  styleUrl: './empty-state.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EmptyState {
  readonly title = input.required<string>();
  readonly text = input<string | null>(null);
}
