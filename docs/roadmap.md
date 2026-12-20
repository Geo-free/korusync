# Roadmap

## Implemented

- Account-scoped Room cache and local-first Flow reads
- Delta transport interface, cursor persistence, and tombstone handling
- Transactional page application and periodic WorkManager refresh
- Android sample and SQLite reference delta server
- Cursor-expiry rebuild using a staging table
- Cache size limits and version 1 to 3 database migrations
- Per-user AES-256-GCM payload encryption with Android Keystore keys
- Multiple independent user clients and background jobs
- Robolectric tests for persistence, replay, reset, migration, and background refresh

## Before stable release

1. Validate the protocol with a real authenticated app backend and network failure scenarios.
2. Add an optional full-database encryption mode for apps that need metadata protection.
3. Add instrumentation coverage on physical devices and multi-process protection.
4. Add typed adapters and integration recipes for common HTTP clients.
5. Verify the Maven namespace, signing and release credentials, and API compatibility policy.
