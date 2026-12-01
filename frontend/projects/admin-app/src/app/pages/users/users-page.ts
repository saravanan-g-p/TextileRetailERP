import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiError, ErrorBanner, LocationsService, Page, PageHeader, StatusBadge, ToastService, TreDateTimePipe, todayInKolkata } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { AdminApi, Role, User } from '../../api/admin-api';

/** Users with their roles per location. New users get a temporary password and must change it at first sign-in. */
@Component({
  selector: 'admin-users-page',
  imports: [FormsModule, ReactiveFormsModule, ErrorBanner, PageHeader, StatusBadge, TreDateTimePipe],
  templateUrl: './users-page.html',
  styleUrl: './users-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UsersPage implements OnInit {
  private readonly api = inject(AdminApi);
  private readonly toast = inject(ToastService);
  protected readonly locations = inject(LocationsService);

  protected q = '';
  protected readonly page = signal<Page<User> | null>(null);
  protected readonly roles = signal<Role[]>([]);
  protected readonly selected = signal<User | null>(null);
  protected readonly creating = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected resetPassword = '';

  protected readonly form = new FormGroup({
    username: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[a-z0-9._-]{3,60}$/)] }),
    displayName: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    email: new FormControl('', { nonNullable: true, validators: [Validators.email] }),
    mobile: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^[0-9+]{10,15}$/)] }),
    roleCode: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    locationId: new FormControl<number | null>(null),
    temporaryPassword: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.minLength(12)] }),
  });

  ngOnInit(): void {
    void this.load(0);
    void this.locations.ensureLoaded();
    void firstValueFrom(this.api.roles()).then((r) => this.roles.set(r)).catch((e) => this.error.set(ApiError.from(e)));
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.users(this.q.trim(), p)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected roleNeedsLocation(): boolean {
    const r = this.roles().find((x) => x.code === this.form.controls.roleCode.value);
    return !!r && r.scopeLevel !== 'ORGANIZATION';
  }

  protected async create(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    try {
      const u = await firstValueFrom(this.api.createUser({
        username: v.username, displayName: v.displayName.trim(), email: v.email || null, mobile: v.mobile || null,
        defaultLocationId: v.locationId, temporaryPassword: v.temporaryPassword,
        roleScopes: [{ roleCode: v.roleCode, locationId: this.roleNeedsLocation() ? v.locationId : null, validFrom: todayInKolkata() }],
      }));
      this.toast.success(`User ${u.username} created. Give them the temporary password in person.`);
      this.form.reset();
      this.creating.set(false);
      await this.load(0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async reset(u: User): Promise<void> {
    if (this.resetPassword.length < 12) {
      return;
    }
    try {
      await firstValueFrom(this.api.resetPassword(u.id, this.resetPassword));
      this.resetPassword = '';
      this.toast.success(`Temporary password set for ${u.username}.`);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async unlock(u: User): Promise<void> {
    try {
      await firstValueFrom(this.api.unlock(u.id));
      this.toast.success(`${u.username} unlocked.`);
      await this.load(this.page()?.page ?? 0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }
}
