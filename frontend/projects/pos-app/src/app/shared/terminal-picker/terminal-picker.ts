import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { SessionService, StatusBadge } from '@tre/platform';
import { PosContext } from '../pos-context';

/** Terminal selector and shift status strip shown on top of every POS page. */
@Component({
  selector: 'pos-terminal-picker',
  imports: [RouterLink, StatusBadge],
  templateUrl: './terminal-picker.html',
  styleUrl: './terminal-picker.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TerminalPicker {
  protected readonly ctx = inject(PosContext);
  protected readonly session = inject(SessionService);

  protected choose(value: string): void {
    this.ctx.chooseTerminal(value ? Number(value) : null);
  }
}
