import { Injectable, computed, effect, inject, signal } from '@angular/core';
import { ApiError, SessionService } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../api/pos-api';
import { ShiftSummary, Terminal } from '../api/models';

const TERMINAL_KEY = 'tre.pos.terminalId';

/**
 * Which terminal this browser is, and the shift open on it. The terminal choice is kept per browser (a till PC is
 * one terminal); it is dropped when the working location changes to one the terminal does not belong to.
 */
@Injectable({ providedIn: 'root' })
export class PosContext {
  private readonly api = inject(PosApi);
  private readonly session = inject(SessionService);

  readonly terminals = signal<Terminal[]>([]);
  readonly terminalId = signal<number | null>(readStored());
  readonly shift = signal<ShiftSummary | null>(null);
  readonly loading = signal(false);
  readonly error = signal<ApiError | null>(null);

  readonly terminal = computed(() => this.terminals().find((t) => t.id === this.terminalId()) ?? null);
  readonly openShift = computed(() => {
    const s = this.shift();
    return s && s.shift.status === 'OPEN' ? s : null;
  });
  /** The open shift if it is the signed-in cashier's. The services record the JWT subject (the username). */
  readonly myShift = computed(() => {
    const s = this.openShift();
    return s && s.shift.cashierUserId === this.session.user()?.username ? s : null;
  });

  constructor() {
    effect(() => {
      const loc = this.session.currentLocationId();
      if (loc !== null) {
        void this.loadTerminals(loc);
      }
    });
  }

  async loadTerminals(locationId: number): Promise<void> {
    this.loading.set(true);
    try {
      const list = (await firstValueFrom(this.api.terminals(locationId))).filter((t) => t.active);
      this.terminals.set(list);
      if (!list.some((t) => t.id === this.terminalId())) {
        this.chooseTerminal(list.length === 1 ? list[0].id : null);
      } else {
        await this.refreshShift();
      }
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.loading.set(false);
    }
  }

  chooseTerminal(id: number | null): void {
    this.terminalId.set(id);
    try {
      if (id === null) {
        localStorage.removeItem(TERMINAL_KEY);
      } else {
        localStorage.setItem(TERMINAL_KEY, String(id));
      }
    } catch {
      /* storage blocked */
    }
    void this.refreshShift();
  }

  async refreshShift(): Promise<void> {
    const id = this.terminalId();
    if (id === null) {
      this.shift.set(null);
      return;
    }
    try {
      this.shift.set(await firstValueFrom(this.api.currentShift(id)));
      this.error.set(null);
    } catch (e) {
      const err = ApiError.from(e);
      this.shift.set(null);
      if (err.status !== 404) {
        this.error.set(err);
      }
    }
  }
}

function readStored(): number | null {
  try {
    const v = localStorage.getItem(TERMINAL_KEY);
    return v ? Number(v) : null;
  } catch {
    return null;
  }
}
