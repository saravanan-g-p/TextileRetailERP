import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiError, ErrorBanner, IfPermissionDirective, InrPipe, Page, PageHeader, SessionService, StatusBadge, ToastService } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { Brand, Category, Color, Hsn, MastersApi, NewVariant, ProductDetail, ProductRow, SizeScale, Uom } from '../../api/masters-api';

/**
 * Products and their variants (size x colour). A product is created first, then variants are generated from the chosen
 * sizes and colours; SKUs and EAN-13 barcodes are allocated by the catalog service when left empty.
 */
@Component({
  selector: 'masters-products-page',
  imports: [FormsModule, ReactiveFormsModule, ErrorBanner, IfPermissionDirective, InrPipe, PageHeader, StatusBadge],
  templateUrl: './products-page.html',
  styleUrl: './products-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProductsPage implements OnInit {
  private readonly api = inject(MastersApi);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionService);

  protected q = '';
  protected status = '';
  protected readonly page = signal<Page<ProductRow> | null>(null);
  protected readonly detail = signal<ProductDetail | null>(null);
  protected readonly creating = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);

  protected readonly categories = signal<Category[]>([]);
  protected readonly brands = signal<Brand[]>([]);
  protected readonly scales = signal<SizeScale[]>([]);
  protected readonly colors = signal<Color[]>([]);
  protected readonly uoms = signal<Uom[]>([]);
  protected readonly hsn = signal<Hsn[]>([]);

  protected readonly form = new FormGroup({
    code: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[A-Z0-9][A-Z0-9-]{1,29}$/)] }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(150)] }),
    description: new FormControl('', { nonNullable: true }),
    categoryId: new FormControl<number | null>(null, Validators.required),
    brandId: new FormControl<number | null>(null),
    hsnCodeId: new FormControl<number | null>(null, Validators.required),
    stockUomId: new FormControl<number | null>(null, Validators.required),
    trackingType: new FormControl<'PIECE' | 'ROLL'>('PIECE', { nonNullable: true }),
    sourceType: new FormControl<'PURCHASED' | 'MANUFACTURED' | 'BOTH'>('PURCHASED', { nonNullable: true }),
    sizeScaleId: new FormControl<number | null>(null),
    mrpApplicable: new FormControl(true, { nonNullable: true }),
    minCutLength: new FormControl<number | null>(null),
    cutIncrement: new FormControl<number | null>(null),
    fabricWidthCm: new FormControl<number | null>(null),
    composition: new FormControl('', { nonNullable: true }),
  });

  // variant generator
  protected readonly pickedSizes = signal<Set<number>>(new Set());
  protected readonly pickedColors = signal<Set<number>>(new Set());
  protected variantMrp: number | null = null;
  protected readonly scaleOfDetail = computed(() => {
    const d = this.detail();
    return d?.product.sizeScaleId ? this.scales().find((s) => s.id === d.product.sizeScaleId) ?? null : null;
  });
  protected readonly comboCount = computed(() => Math.max(1, this.pickedSizes().size) * Math.max(1, this.pickedColors().size));

  ngOnInit(): void {
    void this.load(0);
    void Promise.all([
      firstValueFrom(this.api.categories()), firstValueFrom(this.api.brands()), firstValueFrom(this.api.sizeScales()),
      firstValueFrom(this.api.colors()), firstValueFrom(this.api.uoms()), firstValueFrom(this.api.hsn(null)),
    ]).then(([c, b, s, co, u, h]) => {
      this.categories.set(c.filter((x) => x.active));
      this.brands.set(b.filter((x) => x.active));
      this.scales.set(s);
      this.colors.set(co);
      this.uoms.set(u.filter((x) => x.active));
      this.hsn.set(h);
    }).catch((e) => this.error.set(ApiError.from(e)));
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.products(this.q.trim(), this.status, p)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async open(p: ProductRow): Promise<void> {
    try {
      this.detail.set(await firstValueFrom(this.api.product(p.id)));
      this.pickedSizes.set(new Set());
      this.pickedColors.set(new Set());
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  /** Picking a category fills its default HSN, which the user can still change. */
  protected categoryChanged(): void {
    const c = this.categories().find((x) => x.id === this.form.controls.categoryId.value);
    if (c?.defaultHsnId && !this.form.controls.hsnCodeId.value) {
      this.form.controls.hsnCodeId.setValue(c.defaultHsnId);
    }
  }

  protected async create(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    const roll = v.trackingType === 'ROLL';
    this.busy.set(true);
    try {
      const d = await firstValueFrom(this.api.createProduct({
        code: v.code, name: v.name.trim(), description: v.description.trim() || null, categoryId: v.categoryId!, brandId: v.brandId,
        hsnCodeId: v.hsnCodeId!, stockUomId: v.stockUomId!, trackingType: v.trackingType, sourceType: v.sourceType,
        sizeScaleId: v.sizeScaleId, mrpApplicable: v.mrpApplicable,
        minCutLength: roll ? v.minCutLength : null, cutIncrement: roll ? v.cutIncrement : null,
        fabricWidthCm: roll ? v.fabricWidthCm : null, composition: v.composition.trim() || null,
      }));
      this.toast.success(`Product ${d.product.code} created. Add its variants next.`);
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

  protected toggle(set: 'size' | 'color', id: number): void {
    const s = set === 'size' ? this.pickedSizes : this.pickedColors;
    s.update((cur) => {
      const next = new Set(cur);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  }

  /** One variant per size x colour picked; an axis with nothing picked is left empty (e.g. fabric has no size). */
  protected async addVariants(): Promise<void> {
    const d = this.detail();
    if (!d) {
      return;
    }
    const sizes: (number | null)[] = this.pickedSizes().size ? [...this.pickedSizes()] : [null];
    const colors: (number | null)[] = this.pickedColors().size ? [...this.pickedColors()] : [null];
    const variants: NewVariant[] = sizes.flatMap((sizeId) => colors.map((colorId) => ({ sizeId, colorId, skuCode: null, mrp: this.variantMrp })));
    this.busy.set(true);
    try {
      this.detail.set(await firstValueFrom(this.api.addVariants(d.product.id, variants)));
      this.toast.success(`${variants.length} variant(s) added.`);
      this.pickedSizes.set(new Set());
      this.pickedColors.set(new Set());
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async setStatus(status: 'ACTIVE' | 'DISCONTINUED'): Promise<void> {
    const d = this.detail();
    if (!d) {
      return;
    }
    try {
      this.detail.set(await firstValueFrom(this.api.productStatus(d.product.id, status, d.product.version)));
      this.toast.success(`Product ${status === 'ACTIVE' ? 'activated' : 'discontinued'}.`);
      await this.load(this.page()?.page ?? 0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }
}
