import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** What the gateway tells about the signed-in user (GET /api/session/me). The browser never holds a token. */
export interface SessionUser {
  userId: string;
  username: string;
  displayName: string;
  roles: string[];
  permissions: string[];
  /** Location ids as strings, or "*" for every location. */
  locations: string[];
  defaultLocationId: number | null;
}

const LOCATION_KEY = 'tre.currentLocationId';

/**
 * The signed-in user and the working location. One instance for the shell and all remotes (federation singleton).
 * Permissions only shape the UI; every service enforces them again.
 */
@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly http = inject(HttpClient);
  private readonly userState = signal<SessionUser | null>(null);
  private readonly locationState = signal<number | null>(null);
  private readonly expiredState = signal(false);

  readonly user = this.userState.asReadonly();
  readonly currentLocationId = this.locationState.asReadonly();
  readonly sessionExpired = this.expiredState.asReadonly();
  readonly permissions = computed(() => new Set(this.userState()?.permissions ?? []));
  readonly allLocations = computed(() => (this.userState()?.locations ?? []).includes('*'));

  /** Loads the session; on 401 starts the login at the gateway and never resolves. */
  async load(): Promise<SessionUser> {
    try {
      const me = await firstValueFrom(this.http.get<SessionUser>('/api/session/me'));
      this.userState.set(me);
      this.locationState.set(this.initialLocation(me));
      return me;
    } catch (e: unknown) {
      if ((e as { status?: number }).status === 401) {
        this.login();
        return new Promise<SessionUser>(() => undefined);
      }
      throw e;
    }
  }

  has(permission: string): boolean {
    return this.permissions().has(permission);
  }

  hasAny(permissions: readonly string[]): boolean {
    return permissions.length === 0 || permissions.some((p) => this.permissions().has(p));
  }

  canUseLocation(id: number): boolean {
    const u = this.userState();
    return !!u && (u.locations.includes('*') || u.locations.includes(String(id)));
  }

  selectLocation(id: number): void {
    if (!this.canUseLocation(id)) {
      return;
    }
    this.locationState.set(id);
    try {
      localStorage.setItem(LOCATION_KEY, String(id));
    } catch {
      /* storage blocked: the choice lasts for this page only */
    }
  }

  /** Full-page redirect to the gateway's OAuth2 login; it comes back to the current URL. */
  login(): void {
    window.location.assign('/oauth2/authorization/tre');
  }

  /** Spring Security logout needs a POST with the CSRF token; a form post lets the browser follow the OIDC redirects. */
  logout(): void {
    const form = document.createElement('form');
    form.method = 'POST';
    form.action = '/logout';
    const csrf = document.createElement('input');
    csrf.type = 'hidden';
    csrf.name = '_csrf';
    csrf.value = readCookie('XSRF-TOKEN') ?? '';
    form.appendChild(csrf);
    document.body.appendChild(form);
    form.submit();
  }

  expired(): void {
    this.expiredState.set(true);
  }

  private initialLocation(me: SessionUser): number | null {
    let stored: number | null = null;
    try {
      const raw = localStorage.getItem(LOCATION_KEY);
      stored = raw ? Number(raw) : null;
    } catch {
      stored = null;
    }
    if (stored !== null && (me.locations.includes('*') || me.locations.includes(String(stored)))) {
      return stored;
    }
    if (me.defaultLocationId !== null) {
      return me.defaultLocationId;
    }
    const first = me.locations.find((l) => l !== '*');
    return first ? Number(first) : null;
  }
}

export function readCookie(name: string): string | null {
  const match = document.cookie.split('; ').find((c) => c.startsWith(name + '='));
  return match ? decodeURIComponent(match.substring(name.length + 1)) : null;
}
