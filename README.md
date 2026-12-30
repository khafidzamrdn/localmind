# LocalMind

Local-first AI workspace for Android. LocalMind is a native Kotlin + Jetpack Compose app for chatting with
on-device models and, in later milestones, running an approval-gated coding agent against a user-granted
project workspace.

This repository supports **on-device llama.cpp inference**, **opt-in remote API providers**, a **Termux agent bridge**,
and a **SAF-scoped Projects workspace** with file tools (`file_list`, `file_read`, `file_search`, `file_write`,
`file_delete`), chat file attachments, and message search.

## Status

| Item | State |
| --- | --- |
| Debug APK | Built successfully (`app/build/outputs/apk/debug/app-debug.apk`) |
| Unit tests | Passing (`:app:testDebugUnitTest`) |
| Minimum Android | 10 (API 29) |
| Target SDK | 35 |
| AI backends | llama.cpp `v1.0.0` CPU (`arm64-v8a`, demo fallback) + opt-in remote API providers (OpenAI-compatible & Anthropic) |
| Workspace & file tools | SAF folder grant, file explorer, preview, `file_list`/`file_read`/`file_search` (auto-run read-only) and `file_write`/`file_delete` (approval-gated) |
| Termux tools | Opt-in, off by default; smart mode auto-runs read-only steps, writes need approval |
| Agent budget | 6 steps per request; stops after 2 consecutive failures or a repeated call |
| Network permission | **Opt-in `INTERNET`** — only used for selected remote API providers or approval-gated `web_fetch` calls |
| Design system | Technical Modernism (flat M3 dark/light tokens, custom **`L>_`** mark & geometric icons, `Chat · Models · Tools · Activity · Settings`) |

See [docs/MILESTONE-3.md](docs/MILESTONE-3.md), [docs/MILESTONE-2.md](docs/MILESTONE-2.md), and
[docs/MILESTONE-1.md](docs/MILESTONE-1.md) for historical build reports.

## What works in this build

- **Chat** with streamed responses, left-rail Technical Modernism assistant messages, stop generation, regenerate,
  copy response, copy code, edit a user message and resend, **file attachments** (text/code files attached via SAF
  document picker), and automatic scroll that does not hijack position while reading older messages.
- **Markdown rendering** with headings, lists, quotes, tables, links, inline code, fenced code blocks with
  heuristic syntax highlighting and a copy action.
- **Conversation history drawer** with **title & message-content search**, pin, rename, delete, grouping by date
  (Today, Yesterday, Previous 7 days, Older), plus context-usage indicator in the chat header.
- **Model registry and runtime** with Android SAF import, persisted read grants, GGUF header validation,
  per-model context/threads/batch configuration, load/unload with pre-load memory estimate, and real local CPU
  inference through the bundled llama.cpp JNI backend.
- **Remote API providers (opt-in)** via **Models → API providers**, **Settings → API providers**, or the Chat
  model picker: presets for OpenAI, Gemini, OpenRouter, Anthropic, Groq, DeepSeek, Vikey, Vikey Plan, and Custom
  URLs (including Ollama / LM Studio). API keys are encrypted at rest with **Android Keystore AES-256-GCM**.
  Supports dynamic `/models` fetching, SSE streaming, reasoning blocks (`<thinking>`), and instant stop cancellation.
- **Tools tab & Projects workspace** with organized registry toggles for Workspace File Tools (`OpenDocumentTree`
  folder grant, explorer, preview), Termux Shell Bridge, and opt-in **`web_fetch`** URL reader.
- **Activity tab** displaying tool execution counts, system/RAM meter, status filters (`All`, `OK`, `Failed`,
  `Blocked`, `Declined`), and expandable monospace log rows with copy support.
- **Agent tools (opt-in)**:
  - **Workspace file tools** strictly confined inside the granted folder (path-traversal rejected): `file_list`,
    `file_read`, `file_search` (may auto-run in smart mode); `file_write` (with content preview) and `file_delete`
    always require explicit user approval.
  - **Termux command bridge** (`termux_run`) with risk policy, read-only auto-run allowlist, hard-block list,
    step budget (6), and manual Termux console.
  - **Web Fetch (`web_fetch`)** — opt-in, off by default, strictly approval-gated HTTP/HTTPS GET reader with
    SSRF guards (blocks `localhost`, `.local`, loopback/private/link-local IPs and validates redirect hops),
    HTML-to-text cleaning, and 4,000-character context cap.
- **Settings** persisted with DataStore: dark/light/system theme, 5-language UI selector, system prompt, sampling
  parameters, context length, live tool & network policy status, storage usage, delete all chats, backend status,
  and dynamic app version info.

## What is intentionally not implemented yet

- GPU acceleration. The bundled llama.cpp build is CPU-only; the GPU row is disabled and says so.
- Non-arm64 native builds. Only `arm64-v8a` is packaged; other ABIs use the demo engine for local mode.
- Conversation summarization, chat paging, and line-by-line diff editing inside `file_write`.
- Streaming persistence of partial tokens across process death (partial output is saved on stop, not per token).

No button in the app pretends to do something that is not implemented. Disabled/absent actions are documented
in the UI.

## Architecture at a glance

Single Gradle module with package-level modularity, ready for extraction into `core-*` / `feature-*` modules.

```text
app/src/main/kotlin/com/localmind/app
├── core
│   ├── domain/{model,repository}   # pure Kotlin entities + repository contracts
│   ├── data/{local,repository,settings}
│   ├── gguf                        # pure-Kotlin GGUF parser + SAF validator
│   ├── inference                   # contracts, controller, estimator, demo + llama.cpp engines
│   ├── termux                      # RUN_COMMAND bridge and result receiver
│   ├── tool                        # tool protocol, parser, codec and command risk policy
│   ├── ui/{theme,components,markdown}
│   └── util
├── di/AppContainer.kt              # manual DI
├── feature/{chat,models,projects,settings}
├── navigation
├── AppViewModel.kt
├── LocalMindApplication.kt
└── MainActivity.kt

app/src/main/cpp/localmind_llama.cpp   # JNI bridge to llama.cpp
app/src/main/jniLibs/arm64-v8a/        # committed native payload
scripts/build-native.sh                # reproducible native build
```

Core interfaces: `InferenceEngine`, `ConversationRepository`, `ModelRepository`, `SettingsRepository`.
`ToolRegistry`, `ToolCallParser`, `ToolResultCodec` and `CommandPolicy` implement the Termux tool protocol and
its risk gate. Planned interfaces (`ToolExecutor`, `PermissionManager`, `AgentOrchestrator`,
`WorkspaceRepository`, `ContextManager`) are intentionally **not** stubbed yet; they will be added with their
first real implementations in later milestones.

Stack: Kotlin 2.0.21, AGP 8.7.3, Compose BOM 2024.11.00, Material 3, Navigation Compose, Room 2.6.1 (KSP),
DataStore Preferences, Coroutines/Flow, manual dependency injection.

## Build

Requirements: JDK 17+ (JDK 21 verified), Android SDK Platform 35, Build Tools 35.0.0, Gradle 8.11.1
(the wrapper is committed).

```bash
# local.properties
sdk.dir=/path/to/Android/Sdk

./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Building in Termux (aarch64)

The Android SDK ships an x86_64 `aapt2` binary which cannot run on Termux. Install the Termux `aapt2` package and
pass it as an override; the override is not committed so normal builds are unaffected:

```bash
pkg install aapt2 openjdk-21
export JAVA_HOME=$PREFIX/lib/jvm/java-21-openjdk
./gradlew :app:assembleDebug -Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2
```

The project was built and tested with this setup. `local.properties` is ignored by git.

### Rebuilding the native backend (optional)

`liblocalmind_llama.so` and `libc++_shared.so` are committed under `app/src/main/jniLibs/arm64-v8a`, so a normal
Gradle build needs no NDK. To rebuild them from the pinned llama.cpp `v1.0.0` source:

```bash
pkg install cmake ninja clang
LLAMA_SRC=$HOME/llama-src/llama.cpp-1.0.0 ./scripts/build-native.sh
```

The script uses Termux clang (target `aarch64-unknown-linux-android24`) because the official NDK's toolchain is
x86_64-hosted and cannot run here. See [docs/MILESTONE-2.md](docs/MILESTONE-2.md) for details.

> The debug APK is large (about 69 MB) because it packages the full Material icon set and the native libraries
> without shrinking. A release build with R8 will be significantly smaller; release signing is not configured yet.

## Importing and running models

See [docs/MODEL-IMPORT.md](docs/MODEL-IMPORT.md). Short version: open **Models → Import**, pick a `.gguf` file.
LocalMind validates the header without reading the weights, stores only metadata plus a persisted read grant, and
loads the file on demand (first send, or the **Load** button). The file itself is never copied or deleted.

## Termux tool setup

LocalMind never executes a shell itself. Commands run under Termux's user after you approve them.

1. Install Termux from F-Droid (package `com.termux`). Version **0.109 or newer** is required so stdout,
   stderr and the exit code can be returned to LocalMind.
2. Grant LocalMind *Run commands in Termux*: Android Settings → Apps → LocalMind → Permissions → Additional
   permissions. The manifest requests `com.termux.permission.RUN_COMMAND`.
3. Inside Termux run:

   ```bash
   echo 'allow-external-apps=true' >> ~/.termux/termux.properties
   termux-reload-settings
   ```

   Force-stop and reopen Termux if the setting was added while it was running.
4. Open **Settings → Agent & tool policy → Open Termux console** and run `echo ok` to confirm the bridge.
5. Only then enable **Termux commands** and leave **Auto-run read-only commands** on. Ask the model for something
   like "list the files here, then tell me the largest one"; the read-only steps run by themselves and any write
   still shows a **Run in Termux** card.

The wait limit does not kill a command inside Termux; it only stops LocalMind waiting for the result. A failed
permission or `allow-external-apps` check is reported as a setup hint in the result card.

## Privacy

- Conversations and settings are stored locally in Room and DataStore.
- No analytics, telemetry, network permission or background upload.
- The app never scans storage on its own; files enter the library only through the system document picker.

## Roadmap

1. **Foundation** — done.
2. **Local inference** — done: llama.cpp CPU backend, GGUF validation, load/unload, memory checks, real
   streaming, backend configuration.
3. **Agent core** — in progress: Termux command tool, plan→act→observe loop, risk policy, read-only auto-run,
   step budget and result cards shipped; file tools, a workspace permission engine and a task panel remain.
4. **Workspace** — SAF folder grants, file explorer, project tree, context indexing.
5. **Coding tools** — search/read/write/edit with diff previews and confirmations.
6. **Advanced** — summarization, retrieval, paging, performance and UX polish.
