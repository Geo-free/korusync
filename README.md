# KoruSync

KoruSync is a local-first read cache for Android. It stores server records in Room, serves reads from local storage, and asks the server only for changes after a saved cursor. Updates, deletions, and cursor advancement are committed in one database transaction per page. When a cursor expires, it stages a full feed before replacing visible records.

Android-only Flutter and React Native bridges live in `bridges/flutter/korusync_flutter` and `bridges/react-native`. They call this same Android cache; they do not add iOS support. See [framework bridges](docs/framework-bridges.md) for setup and examples.

**What the app supplies:** an account ID, a collection name, and a `DeltaTransport` adapter for its backend. An SDK cannot infer arbitrary API response shapes or server changes without this contract. Once configured, apps do not need to write their own persistence, cursor, or cache refresh code for those collections.

## Use it

Requirements: JDK 17 and Android SDK 36. The included Gradle wrapper uses Gradle 8.13.

```sh
./gradlew :korusync-android:testDebugUnitTest :korusync-android:assembleRelease :sample-android:assembleDebug
python3 -m unittest discover -s sample_backend/tests
python3 -m sample_backend.server
```

Initialize a client for each signed-in user that the app wants to cache. The app supplies its own stable user ID and authenticated transport. Build clients in `Application.onCreate` so WorkManager can refresh them after process restart:

```kotlin
val cache = KoruSync.Builder(this)
    .accountId(currentUser.id)
    .transport(myDeltaTransport)
    .build()
```

Multiple users can have separate clients in the same process. Records, cursors, encryption keys, and periodic work are isolated by user. Closing one client does not remove another user's cache; `clearAccount()` removes only that user's cache and key.

Use `observe` for local-first UI reads. It emits the current local records and triggers a delta refresh. You can also call `refresh` after a user action, or `get` and `all` for local-only reads.

```kotlin
lifecycleScope.launch {
    cache.observe("notes").collect { records -> render(records) }
}
```

The transport needs one method:

```kotlin
override suspend fun fetchChanges(collection: String, cursor: String?): DeltaPage
```

The server must return only changed records and deletion tombstones since the cursor. KoruSync saves the cursor with those changes, so unchanged records stay in local storage. A periodic WorkManager job refreshes registered collections when network access is available; Android may delay that work. Call `clearAccount()` on sign-out to erase that account's cached records and cursors and close the instance. `close()` keeps records for the next app start. `invalidate("notes")` forces a full rebuild on the next refresh.

Map the server's expired-cursor response, usually HTTP 410, to `CursorExpiredException`. The SDK then requests a full feed with a null cursor, stages every page, and atomically swaps the completed result into the visible cache. The server's full feed must be consistent and include all current records or enough history to reconstruct them.

Cached JSON payloads are encrypted before Room writes them using AES-256-GCM with a fresh nonce for each write. Each user has a separate non-exportable Android Keystore key. The account, collection, and record ID are authenticated as associated data, so moving a ciphertext to another row will fail decryption. Database version 3 migrates prior plaintext payloads to ciphertext. Record IDs, account IDs, collection names, cursors, and versions remain plaintext metadata; this is payload encryption rather than full-database encryption. If a restored database lacks its Keystore key, `CacheDecryptionException` is raised; clear that user's cache and fetch it again. Exclude this disposable cache database from Android Auto Backup.

By default, each collection is limited to 100,000 records, 64 MiB of stored ciphertext, and 1 MiB of plaintext per record. The builder exposes `maxRecordsPerCollection`, `maxCacheBytesPerCollection`, and `maxPayloadBytes`. If a page exceeds a limit, it is rolled back and its cursor does not advance.

The Android sample uses the Python server at `10.0.2.2:8000`. It permits cleartext HTTP only for local development.

## Current limits

- This is a **read cache**. Offline edits and upload synchronization are outside this version.
- The server needs a reliable delta feed. Ordinary full-list endpoints do not become delta endpoints automatically.
- The sample server has no authentication. Production servers must derive the account from authenticated identity, not a query parameter.
- Cached payloads use Android Keystore backed AES-256-GCM. Metadata remains visible in the app database; full-database encryption and OS multi-process use are unsupported.
- The reference server is a protocol demo. Integrate and test a real authenticated backend before releasing an app with KoruSync.

See [architecture](docs/architecture.md), [protocol](docs/protocol.md), [release guide](docs/releasing.md), and [roadmap](docs/roadmap.md).

Maven Central coordinates are planned as `io.github.geo-free:korusync-android:0.1.0-alpha01`; no artifact has been published. The namespace and signing credentials must be configured by the repository owner. Licensed under Apache 2.0.
