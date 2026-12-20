# Architecture

The host registers a collection by observing or refreshing it. `observe(collection)` reads Room records for the configured account and emits them through Flow. It also launches a refresh. A WorkManager job periodically refreshes all registered collections when connected.

For each collection, KoruSync saves an opaque server cursor. `DeltaTransport.fetchChanges(collection, cursor)` returns changed records and deletion tombstones. KoruSync applies each delta page and advances its cursor in the same Room transaction. A failure leaves that page unapplied and its cursor unchanged; the next refresh can replay it. Collection-level mutexes prevent overlapping refreshes of the same collection.

A null cursor starts a full feed. Full feeds are written to a staging table. After the final page, KoruSync replaces visible records and saves the new cursor in one transaction. The old cache stays readable if the feed fails. A transport can throw `CursorExpiredException` to trigger this rebuild. Per-record, per-collection count, and byte limits bound storage.

Before Room writes a JSON payload, KoruSync encrypts it with AES-256-GCM and a fresh random nonce. The 256-bit key is generated in Android Keystore per user and database. Authenticated associated data binds the ciphertext to its user, collection, and record ID. Version 3 migrates existing version 1 and 2 plaintext payloads, including staged rows. The cache remains decryptable across app restarts while the Keystore key exists. Account and record identifiers, versions, cursors, and table structure are not encrypted.

Records and cursors are keyed by account and collection. Multiple user clients can coexist in one app process. Each has its own background job and transport. `clearAccount()` closes one client, removes its cached rows and cursor, and deletes its Keystore key without touching other users. The host decides which users are active by constructing their clients after app startup. OS multi-process use is not supported.

The SDK does not intercept arbitrary HTTP calls. The app chooses which data collections to cache and supplies a backend adapter. The backend must provide change tracking, stable IDs, tombstones, and cursors.
