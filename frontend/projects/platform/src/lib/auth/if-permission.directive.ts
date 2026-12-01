import { Directive, TemplateRef, ViewContainerRef, effect, inject, input } from '@angular/core';
import { SessionService } from './session.service';

/** `<button *treIfPermission="'POS_VOID'">` - renders only for users with any of the permissions. */
@Directive({ selector: '[treIfPermission]' })
export class IfPermissionDirective {
  readonly treIfPermission = input.required<string | string[]>();
  private readonly session = inject(SessionService);
  private readonly template = inject(TemplateRef<unknown>);
  private readonly view = inject(ViewContainerRef);
  private shown = false;

  constructor() {
    effect(() => {
      const p = this.treIfPermission();
      const ok = this.session.hasAny(Array.isArray(p) ? p : [p]);
      if (ok && !this.shown) {
        this.view.createEmbeddedView(this.template);
        this.shown = true;
      } else if (!ok && this.shown) {
        this.view.clear();
        this.shown = false;
      }
    });
  }
}
