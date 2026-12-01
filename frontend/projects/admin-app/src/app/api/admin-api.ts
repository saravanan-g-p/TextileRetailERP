import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { LocationRef, Page, params } from '@tre/platform';
import { Observable } from 'rxjs';

export interface RoleScope {
  id: number;
  roleCode: string;
  roleName: string;
  scopeType: string;
  locationId: number | null;
  validFrom: string;
  validTo: string | null;
}

export interface User {
  id: number;
  username: string;
  displayName: string;
  email: string | null;
  mobileMasked: string | null;
  employeeCode: string | null;
  status: string;
  mustChangePassword: boolean;
  locked: boolean;
  lastLoginAt: string | null;
  defaultLocationId: number | null;
  version: number;
  roleScopes: RoleScope[];
}

export interface Role {
  id: number;
  code: string;
  name: string;
  description: string;
  scopeLevel: string;
  permissions: string[];
}

export interface Location extends LocationRef {
  gstin: string | null;
  stateCode: string | null;
  city: string | null;
  stockHolding: boolean;
  openedOn: string | null;
}

export interface SettingDefinition {
  settingKey: string;
  dataType: string;
  allowedScopes: string[];
  defaultValue: unknown;
  businessRuleId: string | null;
  description: string;
  owningService: string;
  requiresApproval: boolean;
  provisional: boolean;
}

export interface SettingValue {
  id: number;
  settingKey: string;
  scopeType: string;
  scopeRef: string | null;
  value: unknown;
  effectiveFrom: string;
  effectiveTo: string | null;
  status: string;
  changeReason: string | null;
  requestedBy: string;
  approvedBy: string | null;
}

@Injectable({ providedIn: 'root' })
export class AdminApi {
  private readonly http = inject(HttpClient);

  users(q: string, page: number): Observable<Page<User>> {
    return this.http.get<Page<User>>('/api/identity/v1/users', { params: params({ q, page, size: 50 }) });
  }

  createUser(body: {
    username: string; displayName: string; email?: string | null; mobile?: string | null; defaultLocationId?: number | null;
    temporaryPassword: string; roleScopes: { roleCode: string; locationId: number | null; validFrom: string }[];
  }): Observable<User> {
    return this.http.post<User>('/api/identity/v1/users', body);
  }

  resetPassword(id: number, temporaryPassword: string): Observable<void> {
    return this.http.post<void>(`/api/identity/v1/users/${id}/password-reset`, { temporaryPassword });
  }

  unlock(id: number): Observable<void> {
    return this.http.post<void>(`/api/identity/v1/users/${id}/unlock`, {});
  }

  roles(): Observable<Role[]> {
    return this.http.get<Role[]>('/api/identity/v1/roles');
  }

  locations(): Observable<Location[]> {
    return this.http.get<Location[]>('/api/organization/v1/locations');
  }

  settingDefinitions(): Observable<SettingDefinition[]> {
    return this.http.get<SettingDefinition[]>('/api/organization/v1/settings/definitions');
  }

  settingValues(key: string | null): Observable<SettingValue[]> {
    return this.http.get<SettingValue[]>('/api/organization/v1/settings/values', { params: params({ key }) });
  }
}
