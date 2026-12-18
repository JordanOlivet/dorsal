# 004 — The stack: Kotlin, Compose, manual injection, BouncyCastle

Date: 2026-12-18
Status: active

## Context

The mission (`docs/prompt-orca-android.md`, §5) asks for a native Android app built by Gradle from the command line, a reasonable minSdk, a clear and testable architecture with dependency injection and reactive state, secure token storage, a local cache, and tests. ADR-003 adds a WebSocket client and an end-to-end encryption scheme to reimplement byte for byte. This machine has the Android SDK platform 35 and JDK 22.

## Decision

- **Language and UI**: Kotlin, Jetpack Compose, Material 3 with dynamic colour.
- **SDK levels**: minSdk 26 (Android 8.0: notification channels, adaptive icons; the large majority of active devices), compileSdk and targetSdk 35, the platform installed here; raised when a newer platform is installed.
- **Modules**: one `app` module, the layers as packages (`domain`, `protocol`, `data`, `ui`); `domain` and `protocol` import nothing from Android, so the JVM tests reach them (`docs/ARCHITECTURE.md`).
- **Injection**: manual constructor injection through one application container. No DI framework.
- **State**: Kotlin coroutines and `StateFlow`; view models from AndroidX Lifecycle.
- **Network**: OkHttp for the WebSocket; kotlinx.serialization for the JSON.
- **Crypto**: BouncyCastle for X25519, XSalsa20, Poly1305, HKDF-SHA256 and Ed25519; AES-256-GCM from the platform. BouncyCastle has no NaCl `box.before` or `secretbox`: both are assembled in `protocol` (HSalsa20 over the X25519 output; XSalsa20 whose first 32 bytes of key stream key the Poly1305), and the GCM tag moves before the ciphertext (`docs/PROTOCOL.md`). That assembly is the spike's first risk, checked against the test vectors of Orca's sources (R-1.7).
- **Secrets**: an AES-GCM key in the Android Keystore encrypts the credentials; excluded from backups.
- **Cache**: the last snapshot per instance as a JSON file; no database.
- **Markdown and code highlighting**: a maintained Compose library, chosen at R-1.4 in an ADR of its own.
- **Build**: the Gradle wrapper, a version catalog; versions checked at R-1.2 (Gradle 8.8 or later runs on JDK 22).
- **Tests**: JUnit 5 and Robolectric (ADR-001).

## Alternatives considered

- **Hilt**: rejected for now — each interface but `OrcaClient` has one implementation, and a single container of a few dozen lines covers the wiring without annotation processing or its build time. Revisited if the container outgrows one file.
- **Room**: rejected for now — the cache is a snapshot read whole at launch; no query needs a database. Revisited when one does.
- **EncryptedSharedPreferences (security-crypto)**: rejected — deprecated by Google; the Keystore key does the same with no extra library.
- **lazysodium (libsodium through JNI)**: rejected — native libraries complicate the JVM tests and the APK, and BouncyCastle covers every primitive in pure Java.
- **Several Gradle modules from the start**: rejected — packages and an import guard are enough at this size; `domain` and `protocol` move to their own modules if the app grows.
- **XML views**: rejected — Compose is the platform's current UI toolkit, and the Robolectric UI tests of ADR-001 target it.
- **minSdk 29 or later**: rejected — nothing Dorsal needs requires it, and it would shut out older phones still in use.

## Consequences

- The app's dependencies stay few: AndroidX (Compose, Lifecycle, Navigation), OkHttp, kotlinx.serialization, kotlinx.coroutines, BouncyCastle, a Markdown library.
- The wiring is plain code, read in one file.
- The protocol and domain code can move to a pure Kotlin module without change.
