import { Injectable, signal } from '@angular/core';

export interface Toast {
  id: number;
  tone: 'success' | 'danger' | 'info' | 'warning';
  text: string;
}

/** Short confirmations and errors; the shell renders them once for every remote. */
@Injectable({ providedIn: 'root' })
export class ToastService {
  private next = 1;
  private readonly items = signal<Toast[]>([]);
  readonly toasts = this.items.asReadonly();

  success(text: string): void {
    this.push('success', text);
  }

  error(text: string): void {
    this.push('danger', text, 8000);
  }

  info(text: string): void {
    this.push('info', text);
  }

  dismiss(id: number): void {
    this.items.update((list) => list.filter((t) => t.id !== id));
  }

  private push(tone: Toast['tone'], text: string, ms = 4000): void {
    const id = this.next++;
    this.items.update((list) => [...list.slice(-4), { id, tone, text }]);
    setTimeout(() => this.dismiss(id), ms);
  }
}
