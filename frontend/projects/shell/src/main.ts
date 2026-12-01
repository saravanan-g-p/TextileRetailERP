import { initFederation } from '@angular-architects/native-federation';

/*
 * Production: the shell and every remote are served from one origin (the gateway), remotes under /remotes/<app>/.
 * Development with `npm run start:all`: each remote runs on its own ng-serve port (4201-4205), listed in the dev manifest.
 */
const manifest = location.port === '4200' ? 'federation.manifest.dev.json' : 'federation.manifest.json';

initFederation(manifest, {
  hostRemoteEntry: { url: './remoteEntry.json' },
})
  .catch((err) => console.error(err))
  .then((_) => import('./bootstrap'))
  .catch((err) => console.error(err));
