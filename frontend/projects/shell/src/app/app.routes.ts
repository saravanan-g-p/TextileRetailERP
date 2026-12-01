import { loadRemoteModule } from '@angular-architects/native-federation';
import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';
import { Layout } from './layout/layout';
import { NAV } from './nav';
import { Home } from './pages/home/home';
import { Forbidden } from './pages/forbidden/forbidden';
import { NotFound } from './pages/not-found/not-found';

/** Each area is a remote loaded at runtime from federation.manifest.json; the shell only knows its name. */
function area(key: string, remote: string) {
  const nav = NAV.find((a) => a.key === key)!;
  return {
    path: key,
    canMatch: [permissionGuard],
    data: { permissions: nav.permissions },
    loadChildren: () => loadRemoteModule(remote, './routes').then((m) => m.default),
  };
}

export const routes: Routes = [
  {
    path: '',
    component: Layout,
    children: [
      { path: '', component: Home, title: 'Home · TRE' },
      area('pos', 'pos-app'),
      area('inventory', 'inventory-app'),
      area('purchase', 'purchase-app'),
      area('masters', 'masters-app'),
      area('admin', 'admin-app'),
      { path: 'forbidden', component: Forbidden, title: 'No access · TRE' },
      { path: '**', component: NotFound, title: 'Not found · TRE' },
    ],
  },
];
