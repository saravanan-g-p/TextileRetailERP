import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ApiError } from '../../api/api-error';

/** Shows an API problem the way the user can act on it: the message, field errors, and the support reference. */
@Component({
  selector: 'tre-error-banner',
  templateUrl: './error-banner.html',
  styleUrl: './error-banner.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ErrorBanner {
  readonly error = input<ApiError | null>(null);
}
