# Dorsal — architecture

The decisions behind this file: ADR-003 (Dorsal speaks Orca's own remote protocol) and ADR-004 (the stack). The protocol itself is in `docs/PROTOCOL.md`; the product in `docs/SPEC.md`.

## Principles

- **Pure core.** The domain (the model, the state mapping, the counters, the filters, the diff parsing) and the protocol (pairing payload, handshake, framing, RPC) are plain Kotlin with no Android import, tested on the JVM. The Android layer stays thin: Compose screens, the Keystore, the notifications, the foreground service.
- **One boundary to Orca.** Every screen talks to `OrcaClient`, with two implementations: `DemoOrcaClient` and `RemoteOrcaClient`. Switching the source in the settings swaps the implementation; no screen knows which one it has.
- **One connection per instance.** `RemoteOrcaClient` holds one WebSocket and multiplexes every subscription on it (`docs/PROTOCOL.md`).
- **State flows one way.** Sources emit events, the repository folds them into an immutable snapshot (`StateFlow`), view models derive screen states from it, screens render them and send intents back.

## Layers and packages

One Gradle module, `app`, the layers as packages under the app's root package, `io.lakio.dorsal` (ADR-005):

| Package | Holds | May import |
|---------|-------|------------|
| `domain` | the model (`Instance`, `Project`, `Worktree`, `Agent`, `ConversationItem`, `Approval`, `FileChange`), the state mapping, counters, filters, search, the diff parser, the `OrcaClient` interface | Kotlin, kotlinx.coroutines, kotlinx.serialization |
| `protocol` | the pairing offer parser, the E2EE v2 handshake and framing, the RPC envelope, the method calls and their result types, the subscription router | `domain`, kotlinx.serialization, BouncyCastle; no Android, no OkHttp (the socket is an interface) |
| `data` | `RemoteOrcaClient` (OkHttp WebSocket adapter + `protocol`), `DemoOrcaClient` (the scripted fleet and its simulated streaming), the snapshot cache, the instance store, the credential vault | `domain`, `protocol`, Android |
| `ui` | the Compose screens, the view models, the theme, navigation | split by file and guarded (ADR-006): the view models — Kotlin, coroutines, `domain`, `data`, `androidx.lifecycle`, no Android, no Compose; the screens — `domain`, `data`, Android, androidx, the root package |
| `app` (the root package itself) | `MainActivity`, the application container (manual constructor injection), notifications, the foreground service, the deep link `orca://pair` | everything |

The `domain` and `protocol` packages are the candidates for their own Gradle modules (pure Kotlin/JVM) when the app module grows; until then a JUnit test over the sources, `LayerImportsTest`, guards their imports and — since R-1.8 — the `ui` package's too (ADR-006).

## Data model

```mermaid
classDiagram
    Instance "1" --> "*" Project
    Project "1" --> "*" Worktree
    Worktree "1" --> "*" Agent
    Agent "1" --> "1" Conversation
    Conversation "1" --> "*" ConversationItem
    Worktree "1" --> "*" FileChange
    ConversationItem <|-- Message
    ConversationItem <|-- ToolCall
    ConversationItem <|-- DiffItem
    ConversationItem <|-- ApprovalItem
    ConversationItem <|-- QuestionItem
    class Instance { id; name; endpoint; hostKey; deviceId; lastSeen }
    class Project { id; name; ownerRepo; mainBranch; color; icon; pinned; hidden }
    class Worktree { id; projectId; branch; path; linkedPullRequest }
    class Agent { sessionId; worktreeId; kind: chat|terminal; agentType; model; title; state; updatedAt; lastMessage }
```

- `Agent.state` is Dorsal's state (pending, running, needs approval, needs reply, done, error, stopped), mapped from Orca's four states and the items around them (`docs/SPEC.md`); the mapping is one pure function, unit-tested.
- Counters per project and global are derived from the snapshot, never stored.
- Project colour and icon come from Orca (`badgeColor`, `repoIcon`); `pinned`, the per-project notification switch and the per-project default agent and model are Dorsal-side preferences, stored per instance; the default base branch is Orca's (`repo.update`).

## Data flow

```mermaid
flowchart LR
    subgraph Orca host
        R[Orca runtime :6768]
    end
    subgraph Dorsal
        WS[WebSocket - OkHttp] --> E2EE[E2EE v2 session]
        E2EE --> RPC[RPC router: requests, streaming responses]
        RPC --> RC[RemoteOrcaClient]
        DC[DemoOrcaClient] -.or.-> REPO
        RC --> REPO[FleetRepository: snapshot StateFlow]
        REPO --> CACHE[(snapshot cache)]
        REPO --> VM[view models] --> UI[Compose screens]
        UI -- intents --> VM --> REPO --> RC
        REPO --> NOTIF[notifier: one group per project]
    end
    R <== ws:// LAN or tailnet ==> WS
```

- At connect: handshake, auth, `status.get` (protocol version and capabilities checked; an unsupported Orca gets a clear error screen), then the initial lists (repos, worktrees, agents), then the subscriptions that keep them current.
- The open conversation subscribes to its agent session (chat) or reads its transcript and polls on state change (terminal); leaving the screen unsubscribes.
- On disconnect: exponential backoff with a cap, every subscription replayed after the handshake, the snapshot marked stale meanwhile.
- The notifier watches state transitions in the snapshot (to done, to error, to needs-you) and posts per-project grouped notifications, honouring the per-project switch.

## Persistence and security

- **Instances**: name, endpoint, the host's pinned public key, the device id; stored as JSON in the app's private files.
- **Credentials** (the device token, the Ed25519 device key): encrypted with an AES-GCM key held in the Android Keystore; never logged, never in a backup (`allowBackup` excludes them).
- **Snapshot cache**: the last snapshot per instance as a JSON file, written on change with a debounce, read at launch.
- No secret in the code; no cleartext traffic beyond the `ws://` socket, whose payload is end-to-end encrypted by the protocol.

## Testing

- **Unit (JVM)**: `domain` and `protocol` entirely: the state mapping, counters, filters, search, diff parsing, the pairing offer parser, the handshake and framing against the test vectors of Orca's sources, the RPC router, `DemoOrcaClient`; view models with a fake `OrcaClient`.
- **UI (JVM, Robolectric)**: the main screens on the demo fleet (ADR-001).
- **Integration**: `RemoteOrcaClient` against an in-process fake Orca server that replays recorded exchanges (from R-1.7); a manual live probe against a real Orca stays a local tool.
- **End-to-end**: absent (ADR-001); a manual run on a real phone.

## Hot paths

Candidates, measured when they exist (R-1.5 and R-1.6): the decoding and routing of the multiplexed stream with 16 or more active agents, and the dashboard's recomposition when many agents change state at once. The measurement protocol is written with the first measurement.
