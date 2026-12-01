import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';

const ADMIN_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'users' },
  {
    path: 'users', title: 'Users · TRE', canMatch: [permissionGuard], data: { permissions: ['ADMIN_USER_MANAGE'] },
    loadComponent: () => import('./pages/users/users-page').then((m) => m.UsersPage),
  },
  {
    path: 'locations', title: 'Locations · TRE', canMatch: [permissionGuard],
    data: { permissions: ['ADMIN_USER_MANAGE', 'ADMIN_LOCATION_MANAGE', 'ADMIN_SETTINGS_MANAGE'] },
    loadComponent: () => import('./pages/locations/locations-page').then((m) => m.LocationsPage),
  },
  {
    path: 'settings', title: 'Settings · TRE', canMatch: [permissionGuard], data: { permissions: ['ADMIN_SETTINGS_MANAGE'] },
    loadComponent: () => import('./pages/settings/settings-page').then((m) => m.SettingsPage),
  },
];

export default ADMIN_ROUTES;
