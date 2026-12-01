import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiError, ErrorBanner, IfPermissionDirective, Page, PageHeader, StatusBadge, ToastService, TreDateTimePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { MastersApi, Vendor, VendorDetail } from '../../api/masters-api';

/** Vendors with GST treatment, address, credit terms and contacts. Bank account numbers are stored encrypted and shown masked. */
@Component({
  selector: 'masters-vendors-page',
  imports: [FormsModule, ReactiveFormsModule, ErrorBanner, IfPermissionDirective, PageHeader, StatusBadge, TreDateTimePipe],
  templateUrl: './vendors-page.html',
  styleUrl: './vendors-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VendorsPage implements OnInit {
  private readonly api = inject(MastersApi);
  private readonly toast = inject(ToastService);

  protected q = '';
  protected status = '';
  protected readonly page = signal<Page<Vendor> | null>(null);
  protected readonly detail = signal<VendorDetail | null>(null);
  protected readonly creating = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected statusReason = '';

  protected readonly form = new FormGroup({
    code: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[A-Z0-9-]{1,20}$/)] }),
    legalName: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(200)] }),
    tradeName: new FormControl('', { nonNullable: true }),
    gstTreatment: new FormControl('REGISTERED', { nonNullable: true }),
    gstin: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/)] }),
    pan: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^[A-Z]{5}[0-9]{4}[A-Z]$/)] }),
    stateCode: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[0-9]{2}$/)] }),
    addressLine1: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    addressLine2: new FormControl('', { nonNullable: true }),
    city: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    pincode: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[1-9][0-9]{5}$/)] }),
    phone: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^[0-9+ -]*$/)] }),
    email: new FormControl('', { nonNullable: true, validators: [Validators.email] }),
    creditDays: new FormControl(30, { nonNullable: true, validators: [Validators.min(0), Validators.max(365)] }),
    pricesTaxInclusive: new FormControl(false, { nonNullable: true }),
    contactName: new FormControl('', { nonNullable: true }),
    contactPhone: new FormControl('', { nonNullable: true }),
  });

  ngOnInit(): void {
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.vendors(this.q.trim(), this.status, p)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async open(v: Vendor): Promise<void> {
    try {
      this.detail.set(await firstValueFrom(this.api.vendor(v.id)));
      this.statusReason = '';
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  /** The GSTIN carries the state code (first two digits) and PAN (characters 3-12); fill them in for the user. */
  protected gstinChanged(): void {
    const g = this.form.controls.gstin.value.toUpperCase();
    this.form.controls.gstin.setValue(g, { emitEvent: false });
    if (g.length === 15) {
      this.form.patchValue({ stateCode: g.slice(0, 2), pan: g.slice(2, 12) });
    }
  }

  protected async create(): Promise<void> {
    const v = this.form.getRawValue();
    if (this.form.invalid || (v.gstTreatment === 'REGISTERED' && !v.gstin)) {
      this.form.markAllAsTouched();
      return;
    }
    this.busy.set(true);
    try {
      const d = await firstValueFrom(this.api.createVendor({
        code: v.code, legalName: v.legalName.trim(), tradeName: v.tradeName.trim() || null, gstTreatment: v.gstTreatment,
        gstin: v.gstin || null, pan: v.pan || null, stateCode: v.stateCode, addressLine1: v.addressLine1.trim(),
        addressLine2: v.addressLine2.trim() || null, city: v.city.trim(), pincode: v.pincode, phone: v.phone.trim() || null,
        email: v.email.trim() || null, creditDays: v.creditDays, pricesTaxInclusive: v.pricesTaxInclusive, directDeliveryAllowed: false,
        contacts: v.contactName.trim() ? [{ name: v.contactName.trim(), designation: null, phone: v.contactPhone.trim() || null, email: null, isPrimary: true }] : [],
        directDeliveryLocationIds: [], version: null,
      }));
      this.toast.success(`Vendor ${d.vendor.code} created.`);
      this.form.reset();
      this.creating.set(false);
      this.detail.set(d);
      await this.load(0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async changeStatus(status: 'ACTIVE' | 'BLOCKED'): Promise<void> {
    const d = this.detail();
    if (!d || !this.statusReason.trim()) {
      return;
    }
    try {
      const v = await firstValueFrom(this.api.vendorStatus(d.vendor.id, status, this.statusReason.trim(), d.vendor.version));
      this.toast.success(`${v.code} is now ${v.status.toLowerCase()}.`);
      await this.open(v);
      await this.load(this.page()?.page ?? 0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }
}
