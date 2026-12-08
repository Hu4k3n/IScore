# IScore refactoring implementation plan

Reviewed commit `647e13e`. Start with build and migration coverage, then fix ingestion and timer failure handling, extract state from the Activity, and measure history performance. Keep the app in one Gradle module with clear Kotlin package boundaries.

## Review findings

| Priority | Finding and impact | Source |
| --- | --- | --- |
| P1 | **A backward clock change can stall collection until the old time catches up.** The interruption branch clamps the new query start to the old cursor. When that cursor is ahead of the clock, the code writes it back along with the new offset. Later refreshes can keep returning without reading events. This is a source-level failure path. Reproduce it in a deterministic test before changing the reset logic. | [Ingestion and interruption handling](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L287) |
| P1 | **Timer failures can leave the UI showing the wrong state.** The service marks itself running before its first successful poll. An exception from `timerStatus()` or `timerFrame()` can escape a supervised coroutine without a cleanup path. An overlay attachment error is silently discarded, leaving the notification and running state active even if the overlay never attaches. | [Service startup](app/src/main/java/com/reelcounter/timer/TimerService.kt#L73), [polling](app/src/main/java/com/reelcounter/timer/TimerService.kt#L116), [overlay attachment](app/src/main/java/com/reelcounter/timer/TimerService.kt#L177) |
| P1 | **Upgrade and deletion paths lack integration coverage.** Room v1-to-v2 backfills overnight usage from retained sessions, and runtime code also upgrades older score snapshot formats. The tracked tests cover analytics and dashboard calculations. The schema upgrade, persisted data, and a worker refresh racing with delete are outside their coverage. | [Room migration](app/src/main/java/com/reelcounter/data/WellBeingStorage.kt#L70), [snapshot decoding](app/src/main/java/com/reelcounter/data/WellBeingStorage.kt#L51), [snapshot upgrade](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L242), [deletion](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L118), [tracked tests](app/src/test/java/com/reelcounter/analytics/) |
| P2 | **Refresh results hide why data was unavailable.** The Android source returns null for unavailable history, ingestion also returns no replay when there is no advance, and the worker retries whenever an enabled refresh yields no replay. The app cannot use this contract to distinguish a quiet or temporarily unreadable period from a retryable failure. Scheduling also happens after the consent transaction, with no explicit reconciliation if that enqueue is missed. | [OS query](app/src/main/java/com/reelcounter/data/AndroidUsage.kt#L57), [refresh result](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L217), [enable and enqueue](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L75), [worker](app/src/main/java/com/reelcounter/data/CatchUpWorker.kt#L15) |
| P2 | **Business state has several owners.** The Activity coordinates navigation, permission requests, processing, and persistence edits. Composables receive a repository-wide dashboard model that exposes Room preferences and Android app icons. That makes a screen change or mutation failure difficult to exercise independently of Android and storage. | [Activity state and callbacks](app/src/main/java/com/reelcounter/MainActivity.kt#L42), [dashboard model](app/src/main/java/com/reelcounter/data/Dashboard.kt#L7), [app detail inputs](app/src/main/java/com/reelcounter/ui/AppDetail.kt#L25) |
| P2 | **Refresh and rendering costs grow with history.** Dashboard refresh merges full-history inputs and enumerates dates for snapshot maintenance under the same mutex used by timer polling. Trends and App Detail also derive data from full history in composition. The work is visible in source. Its impact on frame time and timer latency needs measurement. | [Repository refresh](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L217), [mutex](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L47), [Trends](app/src/main/java/com/reelcounter/ui/DashboardScreens.kt#L212), [App Detail](app/src/main/java/com/reelcounter/ui/AppDetail.kt#L33) |

The existing pure Kotlin replay and scoring functions, Room transactions, schema exports, and serialized writer are the starting point. The one writer matters because foreground refresh, catch-up work, deletion, and the timer all touch the same reporting state.

## Behavior to preserve

- Keep `com.reelcounter`, the database filename, Room schemas 1 and 2, and the supported upgrade path. Preserve reporting zone, consent, user preferences, install-bound timer selection, and frozen score settings for each reporting day. Settings edits take effect the next reporting day.
- Keep the app offline, with tracking opt-in and optional recent import. Pausing or deleting establishes an import boundary. Deletion clears collected history and score snapshots, preserves preferences, and starts a new collection generation if collection stays enabled. Preserve the distinction between missing, partial, and confirmed zero usage. [Manifest](app/src/main/AndroidManifest.xml#L3), [backup rules](app/src/main/res/xml/backup_rules.xml), [device transfer rules](app/src/main/res/xml/data_extraction_rules.xml)
- Preserve the running app’s **daily cumulative timer** and **version 3 weighted shared-budget Brain Score**. The original plan describes a per-visit timer and the Phase 2 plan describes per-app quotas. Use current code and tests as the characterization baseline. Update those descriptions once the behavior is captured in fixtures. Leave product changes to the timer or formula for a separate decision. [Timer settings](app/src/main/java/com/reelcounter/ui/SettingsScreens.kt#L156), [timer calculation](app/src/main/java/com/reelcounter/data/UsageRepository.kt#L196), [score policy](app/src/main/java/com/reelcounter/analytics/WellBeing.kt#L45), [original plan](IMPLEMENTATION_PLAN.md), [Phase 2 plan](PHASE_2_IMPLEMENTATION_PLAN.md)

## Target architecture

| Boundary | Responsibility |
| --- | --- |
| `analytics` | Pure Kotlin event replay, day splitting, score calculation, and reporting policy. Pass in time, zone, and data. |
| `data` | Room rows and mappers, Android usage and package adapters, and one application-scoped usage coordinator. The coordinator serializes state transitions and transactions. Publish immutable snapshots after committed changes. |
| `ui` | Route-level state holders or ViewModels expose immutable screen state and accept typed actions. Presentational composables render it and report user input. Keep Activity Result launchers and permission intents at the Android UI boundary. |
| `timer` | Keep the Android service as the lifecycle owner. Extract polling decisions and isolate notification and window operations. Read or request ingestion through the shared usage coordinator. |
| `ReelCounterApp` | Wire dependencies in an application-scoped container. Inject wall time, monotonic time, boot count, usage events, and coroutine dispatchers at their use sites. Manual dependency injection fits the current size. |

Use a pure projection from reporting inputs to screen state wherever display logic needs sorting, coverage decisions, or scoring. Keep platform-specific icon loading at the UI boundary. Add new abstractions where tests or multiple entry points need a seam. [Android architecture recommendations](https://developer.android.com/topic/architecture/recommendations)

## Implementation sequence

### 1. Establish the baseline and add regression coverage

- Create a root README with JDK 17, Android SDK 36, Android Studio or command-line setup, usage access instructions, and build commands. Add a pull-request workflow for the wrapper, unit tests, lint, and debug assembly. Use an emulator job for migration and smoke tests once those tests exist.
- Add an instrumentation runner, Room migration tests using the checked-in schemas, and small v1/v2 fixtures. Include reconciled and unreconciled overnight totals, opted-in and paused checkpoints, app preferences, and existing score snapshots. Validate the migrated schema and query row values. Cover fresh v2 installation and v2 reopen. [Room migration guidance](https://developer.android.com/training/data-storage/room/migrating-db-versions), [MigrationTestHelper](https://developer.android.com/reference/androidx/room/testing/MigrationTestHelper)
- Capture expected outputs for incomplete data, midnight and DST, next-day score edits, and current timer semantics. Keep the existing 16 analytics tests as the starting suite. Add target tests for settings, migration, or coordination where the current suite cannot catch regressions.

**Accept when** the documented commands work on a clean checkout, the migration and characterization fixtures pass, and CI runs the same checks on pull requests.

### 2. Isolate ingest policy and fix recovery

- Extract event-source and time dependencies plus checkpoint encoding from `UsageRepository`. Characterize the existing stable watermark and provisional replay before changing their implementation. Keep the database filename, schema, JSON keys, and transaction boundaries during the extraction.
- Keep checkpoint, daily totals, sessions, and coverage atomic. A retry after an interrupted write must replay the same interval exactly once. Make delete and pause use the same writer. Preserve valid score settings and snapshot versions. Treat malformed persisted values explicitly. Reset an unreadable transient checkpoint state to unknown coverage at a verified boundary, and make unsupported or unreadable score snapshots unavailable without rewriting them or clearing user data.
- Fix clock rollback by creating a new verified segment and separating the cursor for that segment from the consent and deletion boundary. Resume once fresh events can be attributed safely. If timestamp overlap makes old and new events indistinguishable, record a coverage gap for that interval. Test rollback with a previously committed cursor and a prior deletion barrier.
- Return explicit ingest outcomes for successful progress, successful no-op, access or consent loss, and temporary source failures. Have the worker retry temporary failures and reconcile the unique periodic work against persisted consent when the app starts or consent changes. Keep database consent authoritative during races with queued work. [WorkManager work requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)

**Accept when** interleaved worker, foreground, and timer requests do not double-count. Reboot, clock changes, permission loss, and retries leave unknown intervals marked as such. Refresh after deletion cannot restore deleted rows. The worker completes routine no-op runs without entering a retry loop.

### 3. Make the floating timer recoverable

- Give the timer explicit stopped, starting, running, and failed states. Surface start and rendering failures in Timer Settings. Put frame reads and window operations behind testable boundaries, with one active polling job and one teardown path for the overlay, notification, and listeners. Handle coroutine cancellation separately from operational failures.
- Treat ordinary ineligibility such as switching apps or locking the device as a hidden overlay state. On access revocation or a repeated window failure, end the service session and expose a reason. Keep revision checks so a stale frame cannot reattach an overlay after deselection. Retain user-initiated start, notification Stop, and the existing service type. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)

**Accept when** start failure and overlay failure cannot leave a false running state. Verify repeated Start and Stop, lock and unlock, permission revocation, notification denial, uninstall and reinstall, app switching, midnight reset, and process death on the device matrix below.

### 4. Move screen state and actions out of the Activity

- Start with Settings to cover analytics consent, delete confirmation, edits, and timer status. Move asynchronous commands to a state holder with explicit in-progress and failure states. Use typed actions such as `setDailyBudget`, `setAppGoal`, and `setTimerSelected` in place of UI callbacks that edit Room rows directly.
- Move Today, Trends, and App Detail projections next. Keep route arguments and selected dates restorable across rotation and process recreation. Keep purely visual controls local to Compose. Move visible labels and accessibility strings to resources while editing their screens.
- Keep the current route structure until the new screen contracts are exercised. Assess a navigation-library change only if route restoration or back-stack requirements justify it.

**Accept when** all current destinations retain their back behavior and selected dates, permission results reach the intended screen, and failed writes show recoverable feedback. Exercise the views with screen fixtures and verify important controls with TalkBack and large font settings.

### 5. Bound work as history grows

- Record baseline refresh duration, writer wait time, timer frame latency, and rendering traces on the same device with synthetic 7-day, 30-day, and one-year histories. Include idle analytics, active overlay polling, and All history.
- Move aggregation and score projection out of composition. Query the requested date range and selected package, including the preceding reporting day when scoring needs it. Reuse committed projections between refreshes. Keep All history available and use compact summaries with exact drill-down. Apply any index or schema changes in a separate migration with before-and-after evidence.
- Keep writes serialized. Move expensive read-side work out of the critical section using an immutable captured snapshot or consistent Room read. Use the generation or revision to discard stale output after delete, pause, or settings edits.

**Accept when** 7-day and 30-day reads are bounded to the selected range and documented lookback, and timers and charts produce equivalent results against the same fixtures. Attach before-and-after traces and report any remaining bottleneck.

## Verification and rollout

| Check | Coverage |
| --- | --- |
| Every pull request | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`. Add `./gradlew :app:connectedDebugAndroidTest` on a configured emulator for migration and critical flows. |
| Data integrity | Fresh install and in-place upgrade from a populated v1 and v2 database. Compare consent, preferences, raw usage, coverage, and score outputs using synthetic data. Verify restart and retry after deletion. |
| Device matrix | API 29 for minimum support, API 33 for notification permission, and API 36 for target behavior. Use a physical device for the overlay, permission revocation, sleep, and timing checks. |
| Release | Merge each phase independently after its checks. Keep bug fixes distinguishable in review from structural moves. Use an internal build to verify an in-place upgrade before distributing changes broadly. Keep Room schema changes in their own tested step so a rollback never relies on opening a newer database with an older app. |

A fresh run of unit tests, lint, and debug assembly was attempted during this review. The Gradle wrapper download was blocked before any task started. Existing local XML reports show 16 passing tests from an earlier run. The reports predate the reviewed commit and cannot establish its build status. Device behavior remains to be verified during implementation.

## Implementation status

- The app now reanchors collection after a clock discontinuity and distinguishes routine no-progress reads from retryable failures. The timer publishes explicit lifecycle and failure states. Settings sends typed actions to the ViewModel.
- Room still uses schema v2. Migration, clock rollback, and deletion tests use synthetic data. CI runs the Android build checks and adds an emulator job for instrumentation.
- Local verification passed 20 unit tests, four instrumentation tests on Android 16 (API 36), and debug APK assembly. Lint reported zero errors and 12 version-update advisories. Dependency upgrades were kept outside this change.
- On the API 36 emulator, analytics enabled successfully, the timer appeared over Calendar and hid on screen sleep, and revoking overlay permission stopped the timer and displayed a reason.
- Committed usage is indexed by reporting date. A warm refresh reuses unchanged days and applies provisional usage to the affected days. The commit query reads only the updated date interval. The first dashboard load still builds the index from retained history.

A focused JVM check compared the old full-history merge and Today row sort to the new indexed projection for one provisional update. Both produced the same rows in every fixture. Each result is the median of 125 samples after warm-up, using 80 apps per day.

| Synthetic history | Full-history merge | Indexed update |
| --- | ---: | ---: |
| 7 days | 0.216 ms | 0.059 ms |
| 30 days | 0.407 ms | 0.040 ms |
| 365 days | 4.544 ms | 0.069 ms |

Physical-device timer latency, rendering traces, and release rollout checks remain open.
