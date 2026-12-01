import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError, ErrorBanner, PageHeader, StatusBadge, TreDatePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { AdminApi, SettingDefinition, SettingValue } from '../../api/admin-api';

/**
 * Business-rule settings and their values by scope. Provisional rules (e.g. BR-TAX-09) are marked: they are defaults
 * waiting for the CA's confirmation. Changes go through the settings API with approval (maker-checker).
 */
@Component({
  selector: 'admin-settings-page',
  imports: [FormsModule, ErrorBanner, PageHeader, StatusBadge, TreDatePipe],
  templateUrl: './settings-page.html',
  styleUrl: './settings-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SettingsPage implements OnInit {
  private readonly api = inject(AdminApi);
  protected readonly defs = signal<SettingDefinition[]>([]);
  protected readonly values = signal<SettingValue[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly filter = signal('');
  protected readonly selected = signal<SettingDefinition | null>(null);
  protected readonly shown = computed(() => {
    const f = this.filter().toLowerCase();
    return this.defs().filter((d) => !f || d.settingKey.includes(f) || d.description.toLowerCase().includes(f));
  });

  async ngOnInit(): Promise<void> {
    try {
      this.defs.set(await firstValueFrom(this.api.settingDefinitions()));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async pick(d: SettingDefinition): Promise<void> {
    this.selected.set(d);
    try {
      this.values.set(await firstValueFrom(this.api.settingValues(d.settingKey)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected show(v: unknown): string {
    return typeof v === 'string' ? v : JSON.stringify(v);
  }
}
