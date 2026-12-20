# Flutter and React Native on Android

Both bridges use the `korusync-android` Room cache. Records are encrypted with the same per-account Android Keystore AES-256-GCM keys. Android 6.0 (API 23) or newer is required. The bridges do not run on iOS or other Flutter/React Native targets.

The bridge transport calls `GET {baseUrl}/delta/{collection}` with an optional `cursor` query parameter and an optional `Authorization: Bearer {bearerToken}` header. The server must implement the [delta-feed contract](protocol.md) and derive the account from validated authentication. For the demo server only, use the account ID as the bearer token. Use HTTPS with a real backend. The app must grant Android `INTERNET` permission.

## Local installation before publication

The Android artifact and framework packages have not been published. From this repository, publish the Android AAR to your local Maven repository:

```sh
./gradlew :korusync-android:publishToMavenLocal
```

Ensure the consuming Android build searches `mavenLocal()` in its dependency repositories. The bridges declare `io.github.geo-free:korusync-android:0.1.0-alpha01`. After a Maven Central release, `mavenLocal()` is unnecessary.

For Flutter, add the package by local path in the app's `pubspec.yaml`:

```yaml
dependencies:
  korusync_flutter:
    path: /path/to/korusync/bridges/flutter/korusync_flutter
```

Then use it in an Android build:

```dart
final cache = KoruSyncFlutter(currentUser.id);
await cache.open(baseUrl: 'https://api.example.com', bearerToken: accessToken);
final local = await cache.all('notes'); // immediate local read
final update = await cache.refresh('notes'); // changed records only
final current = await cache.all('notes');
await cache.clearAccount(); // on sign-out
```

For React Native, install the local package from a checkout:

```sh
npm install /path/to/korusync/bridges/react-native
```

Rebuild the Android app so React Native autolinks the native module:

```js
import { KoruSync } from '@geo-free/korusync-react-native';

const cache = new KoruSync(currentUser.id);
await cache.open({ baseUrl: 'https://api.example.com', bearerToken: accessToken });
const local = await cache.all('notes');
await cache.refresh('notes');
const current = await cache.all('notes');
await cache.clearAccount();
```

`all` and `get` read only local storage. `refresh` applies delta pages and tombstones; `invalidate` forces a full rebuild. `close` keeps data for the next app start; `clearAccount` deletes that user's data and key. Call `open` once per account after the app starts, and reopen after `close` or when the auth token changes. WorkManager refreshes collections registered through `refresh` while the native client has been initialized. Framework bridge clients are closed when their engine is detached; initialize again after a process restart.
