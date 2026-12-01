import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { LocationsService, SessionService } from '@tre/platform';
import { NAV } from '../../nav';

@Component({
  selector: 'app-home',
  imports: [RouterLink],
  templateUrl: './home.html',
  styleUrl: './home.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Home {
  protected readonly session = inject(SessionService);
  protected readonly locations = inject(LocationsService);
  protected readonly areas = computed(() =>
    NAV.filter((a) => this.session.hasAny(a.permissions)).map((a) => ({
      ...a,
      first: a.links.find((l) => this.session.hasAny(l.permissions))?.path ?? '/',
    })),
  );
  protected readonly greeting = computed(() => {
    const h = Number(new Intl.DateTimeFormat('en-IN', { hour: 'numeric', hour12: false, timeZone: 'Asia/Kolkata' }).format(new Date()));
    return h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening';
  });
}
