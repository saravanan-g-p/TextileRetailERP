import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { LocationsService, SessionService, ToastHost } from '@tre/platform';
import { NAV } from '../nav';

/** Top bar (location switcher, user, sign out), side navigation filtered by permission, toasts. */
@Component({
  selector: 'app-layout',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, ToastHost],
  templateUrl: './layout.html',
  styleUrl: './layout.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Layout {
  protected readonly session = inject(SessionService);
  protected readonly locations = inject(LocationsService);
  protected readonly navOpen = signal(false);

  protected readonly areas = computed(() =>
    NAV.filter((a) => this.session.hasAny(a.permissions)).map((a) => ({
      ...a,
      links: a.links.filter((l) => this.session.hasAny(l.permissions)),
    })),
  );

  protected readonly myLocations = computed(() => {
    const all = this.locations.all();
    return this.session.allLocations() ? all : all.filter((l) => this.session.canUseLocation(l.id));
  });

  protected readonly initials = computed(() =>
    (this.session.user()?.displayName ?? '?')
      .split(/\s+/)
      .map((w) => w[0])
      .join('')
      .slice(0, 2)
      .toUpperCase(),
  );

  protected onLocation(value: string): void {
    this.session.selectLocation(Number(value));
  }
}
