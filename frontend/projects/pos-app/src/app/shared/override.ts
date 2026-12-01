import { ApiError } from '@tre/platform';
import { OverrideNeed } from './override-dialog/override-dialog';

/** The 403 codes that ask for a supervisor; everything else is a plain error. */
const OVERRIDE_CODES = new Set([
  'SAL-403-DISCOUNT-LIMIT', 'SAL-403-VOID-APPROVAL', 'SAL-403-RETURN-WINDOW', 'SAL-403-CASH-REFUND-LIMIT',
]);

export function overrideNeed(e: ApiError, value: number | null, group: OverrideNeed['reasonGroup']): OverrideNeed | null {
  if (e.status !== 403 || !OVERRIDE_CODES.has(e.code)) {
    return null;
  }
  const action = e.prop('overrideAction');
  const referenceType = e.prop('referenceType');
  const referenceId = e.prop('referenceId');
  if (!action || !referenceType || !referenceId) {
    return null;
  }
  return { action, referenceType, referenceId, value, message: e.detail, reasonGroup: group };
}
