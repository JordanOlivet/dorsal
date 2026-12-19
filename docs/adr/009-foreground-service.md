# 009 — The background watch: an opt-in foreground service of type specialUse

Date: 2026-12-19
Status: active

## Context

docs/SPEC.md "Notifications": the local notifications work while the app holds its connection, and "an opt-in foreground service keeps the connection while the app is in the background". Android 14 (API 34) and later require every foreground service to declare a type and hold its permission; targetSdk 37 (ADR-005) is far past that. Dorsal's connection is one WebSocket to the user's Orca host (ADR-003): the service must keep the process — and the socket — alive while the user supervises from the phone, and the user opts in.

## Decision

The service is `FleetWatchService` (the root package, where ARCHITECTURE.md places it), of type `specialUse`: the socket is a supervision channel, not a data sync, a media stream or a location feed. The manifest declares `FOREGROUND_SERVICE_SPECIAL_USE` and the `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` the platform asks of that type.

- **Opt-in**: the settings' "Keep the connection in background" switch (`AppSettings.backgroundConnection`) starts and stops it, and the application restarts it at launch when the setting stands. Nothing else starts it.
- **START_STICKY**: when the system kills it, it comes back — the watch is the point.
- **No logic**: an ongoing low-importance notification whose tap opens the app. The notifications themselves are `FleetNotifier`'s (one group per project, the per-project switch honoured), and the connection is `RemoteOrcaClient`'s; the service only keeps the process alive for both.

## Alternatives considered

- **`dataSync`**: the platform caps it at six hours per 24 and it is meant for app-driven sync adapters; a supervision socket held open is neither, and the cap would cut the watch mid-session.
- **No service**: the connection dies when Android freezes the backgrounded process, and the notifications stop arriving — the feature's whole point.
- **A wake lock or a periodic job**: same caps as `dataSync` or none of the persistence, and the wrong tools for "keep my connection alive"; the foreground service is the platform's answer.

## Consequences

- The user sees a persistent notification while the watch stands — the platform's requirement and the honest signal that Dorsal is watching.
- The notification permission (`POST_NOTIFICATIONS`, API 33+) is asked from the settings; without it the watcher logs once and posts nothing.
- Beyond Robolectric's shadows the service is not testable on the JVM: its real background behaviour is a device-run point, and the report says so until the run closes it.
