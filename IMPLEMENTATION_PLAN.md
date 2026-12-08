# IScore implementation plan

> Original product plan. See the [refactor plan’s behavior baseline](REFACTOR_IMPLEMENTATION_PLAN.md#behavior-to-preserve) for the current timer and scoring rules.

IScore is an offline Android app for understanding app use in the same way a training dashboard helps you understand activity over time. It will reproduce MinST’s usage analytics and add a live session timer over apps the user individually selects. The visual direction borrows WHOOP’s emphasis on a clear daily reading and drill-downs, with original charts, navigation, and styling.

## Product decisions

| Decision | Proposed behavior |
| --- | --- |
| Platform | Native Android, with Android 10 (API 29) as the proposed minimum. Build with Kotlin and Gradle, use Jetpack Compose for the UI, Room for local storage, and WorkManager for catch-up imports. Choose the target SDK against the distribution requirements at release. |
| Analytics consent | Off on first launch. After the user opts in and grants Android Usage Access, collect foreground usage for eligible launchable apps on the current Android profile. This gives the dashboard a meaningful total and gives per-app rankings a defined population. |
| Floating timer consent | Off for every app by default. The user can turn on **Show timer** separately for each eligible app. Android’s **Display over other apps** permission and the user’s **Start floating timer** action are also required. |
| What the timer shows | Elapsed time for the current continuous foreground visit. Leaving the app, locking the screen, or switching to another selected app ends the visit. Returning to the app starts a new timer. The dashboard shows daily cumulative time. |
| Scope | Include MinST’s analytics, in-app daily goal progress, Social Media usage, and Brain Score with five illustrated tiers. Put break reminders and “used more than yesterday” notifications in a follow-up. |
| Offline operation | Setup, app selection, live timing, charts, history, categories, and Brain Score all work in airplane mode. Data and preferences stay on the device. |

The workspace has no application scaffold. This plan assumes a new Android project and a behavioral reimplementation of MinST. The reviewed revision did not surface a project-wide license. Use its observed metrics as a reference and write original code and assets. [MinST source revision](https://github.com/kumarpiyushraj/MinST-Minimize-Screen-Time/tree/11679abb582d950e307004f4b753bddf7494aa5c), [GitHub licensing guidance](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository)

## Analytics to reproduce

The reference is MinST’s usage timeline, app detail view, event processor, and history worker. MinST’s extended chart becomes available after enough history for the seven-day view. A fixed 30-day view is a proposed IScore addition. [UsageStatsActivity](https://github.com/kumarpiyushraj/MinST-Minimize-Screen-Time/blob/11679abb582d950e307004f4b753bddf7494aa5c/app/src/main/java/com/inc/minst1/UsageStatsActivity.java), [AppDetailActivity](https://github.com/kumarpiyushraj/MinST-Minimize-Screen-Time/blob/11679abb582d950e307004f4b753bddf7494aa5c/app/src/main/java/com/inc/minst1/AppDetailActivity.java), [UsageStatsHelper](https://github.com/kumarpiyushraj/MinST-Minimize-Screen-Time/blob/11679abb582d950e307004f4b753bddf7494aa5c/app/src/main/java/com/inc/minst1/UsageStatsHelper.java), [DataSaveWorker](https://github.com/kumarpiyushraj/MinST-Minimize-Screen-Time/blob/11679abb582d950e307004f4b753bddf7494aa5c/app/src/main/java/com/inc/minst1/DataSaveWorker.java)

| View | Metric | Calculation and display |
| --- | --- | --- |
| Today | Total and app breakdown | Sum measured foreground time across eligible apps. Show each app’s duration and share of the total. Offer **Last hour** and **Earlier today** groupings based on latest observed foreground use. An app currently in use belongs in **Last hour**. |
| App detail | Today, opens, last used, and rank | Rank by today’s measured duration among eligible apps with usage. Treat a package re-entry as a new open only when it occurs more than 30 seconds after the previous observed entry for that package. Count the first entry when there is no prior entry. Same-package activity changes do not count as opens. |
| App detail | Average session | Divide today’s foreground time by today’s debounced opens, as MinST does. Label it **Estimated time per open**. Hide it when opens are zero, including a session that started yesterday and carried into today. |
| App detail | Weekly average and busiest day | Show a seven-day bar chart including today. Calculate the average over days with usage and label it **Average on days used**. Choose the latest tied busiest day. Leave the busiest day blank if no usage was recorded. |
| App detail | Day and week changes | Compare today so far with yesterday and the latest seven calendar days with the previous seven. Mark comparisons containing an unfinished day as partial. Show absolute time deltas and use percentages only with a positive baseline. |
| App detail | Long-term average and chart | Show average usage across recorded historical days with usage, labeled accordingly. Offer **All history** with a line chart once more than seven usage days are recorded. Add a **30 days** view when the time span is available. |
| App detail | Streak and usage pattern | Count consecutive calendar days through today with over 30 seconds of measured use. Compare mean usage on observed weekdays and weekends, including fully observed zero-use days. Show **Evenly used** if the difference is under five minutes. Require observations in both groups. |
| App detail | Late-night use and forecast | Late-night use is measured time from 10 p.m. to midnight on the reporting date. From 10 a.m., estimate the day’s total as usage so far divided by the elapsed fraction of the reporting day. Label it **Estimate** and suppress it when there is no use or today’s coverage is incomplete. |
| App detail | Daily time goal | Optional per app. Compute progress from today’s measured duration and the current goal. Show the amount over the goal in text when exceeded. |

Distinguish a confirmed zero from missing history. Draw gaps for missing days, exclude them from averages, and withhold comparisons that need unavailable baselines. Show partial totals as measured so far. If a streak reaches an unknown day, show the confirmed run with an **At least** label. Use local calendar boundaries in the reporting time zone captured at setup and shown in Settings. During travel, keep that zone for consistent history. Split foreground duration at midnight and at 10 p.m. when calculating late-night use. Count an open on its start date. Use the actual duration of a calendar day for forecast math so daylight-saving changes work.

## Social Media and Brain Score

### Offline app categories

Bundle a starter list of common social apps keyed by Android package ID. Assign these to **Social Media** and put unmatched apps in **Other**. Let users change either assignment under **App detail → Category**. Apply the current assignment when displaying retained history. Show **Social media today** and its contributing apps on Today, with a daily breakdown in Trends. All classification and preferences stay on the device.

### Daily scoring

Brain Score measures how much time the user spends in counted apps. Start each reporting day at **100** and subtract one point for each completed four weighted minutes of foreground use. Social Media time counts **1.5×** and other counted time counts **1×**. Count eligible apps by default and let users exclude essentials per app with **Count toward Brain Score**. Excluded time still appears in usage totals and category charts. Calculate from measured durations before rounding any displayed times.

```text
weighted minutes = other counted minutes + 1.5 × counted Social Media minutes
Brain Score = max(0, 100 − floor(weighted minutes ÷ 4))
```

For example, 60 minutes of Social Media plus 60 minutes of other counted use yields **63 · Feed Regular**. Four hours of Social Media yields **10 · Chronically Online**. A day with confirmed coverage and zero counted use scores **100**. With continuous coverage through the present, show today’s score as **So far**. If collection is active and some counted use was recorded today, show an **Estimate** when coverage has gaps. The estimate uses measured time and can be higher than a score with full coverage. Show **Insufficient data** for past days with gaps, for days with no coverage, and when all eligible apps are excluded. The score resets at the reporting day boundary used by the rest of the analytics.

Compute the current value and seven-day trend on-device from the same per-package daily durations used elsewhere in the dashboard, including the provisional contribution to today. Derive scores from the user’s current categories and exclusions, so changing either also updates historical scores. On Today, show the tier name alongside the number and open a breakdown with the top app contributions, counted time, and the Social Media multiplier. Keep eligible apps and per-app timer opt-in independent of score settings.

### Tier colors and motion graphics

Use neutral graphite surfaces and set the app-wide accent from the current Brain Score tier. Apply it to the illustration, score, Today score-card tint, selected navigation and chart marks, progress fills, primary actions, and enabled switches. Use cyan as the fallback when the score has no tier. Keep independent status colors for errors and goal overages. Pair color with text or shape and verify contrast for each accent on its actual surfaces.

Use original dimensional miniatures with soft lighting and localized motion, taking inspiration from Samsung Weather’s atmospheric illustrations. The four phone tiers share one device silhouette. Grass blades sway from their base, feed cards move inside the screen, and translucent curls rise above the device to show heat. The score and tier label stay still. [Approved animated illustration](design/brain-score-motion.html), [Editable Canva storyboard](https://canva.link/z0h017x7qi6ubo9)

| Score | Tier | Accent | Motion graphic |
| --- | --- | --- | --- |
| 85–100 | **Touching Grass** | Mint `#A0EFBB` | Long grass sways slowly in the wind. Stagger the blades’ motion so they bend at different times. |
| 70–84 | **Casual Scroller** | Cyan `#78E5E6` | The phone gently lights up, scrolls at 10% speed, and turns off. Briefly hold the dark screen before repeating. |
| 50–69 | **Feed Regular** | Periwinkle `#A0B4FF` | The phone stays lit and scrolls continuously at 40% speed. It visibly vibrates every 3 seconds. |
| 25–49 | **One More Scroll** | Amber `#FFC77F` | The phone continuously scrolls at 75% speed, visibly vibrates every second, and shows rising heat every 4 seconds. |
| 0–24 | **Chronically Online** | Coral `#FF8998` | The phone continuously scrolls at 90% speed, visibly vibrates every second, and shows rising heat every second. |

Build the five illustrations with Compose Canvas using bundled assets. All scroll rates are relative to one baseline. At 100% speed, one repeated feed segment travels its own height in 1.5 seconds, independent of display density. Keep scroll speed linear, ease the screen brightness and heat cues, and convey vibration with a short movement of the illustrated phone. These effects do not trigger device haptics or represent device temperature.

Run loops only while the illustration is visible and the app is in the foreground. Stop off-screen work, reset the loop when the tier changes, and offer **Replay** in the score breakdown. With system animations disabled, show a still image and retain the tier’s text and accent. Keep the score and control positions fixed. All illustrations and motion work in airplane mode.

## Android tracking and storage

```mermaid
flowchart LR
    A[Android UsageEvents] --> B[Package-level session reducer]
    B --> C[Room history and daily totals]
    C --> D[Today, Trends, and App Detail]
    B --> E[Live foreground state]
    E --> F[Timer eligibility]
    G[Per-app opt-in, OS permissions, and device state] --> F
    F --> H[Floating session timer]
```

Use `UsageStatsManager.queryEvents()` for activity resume and pause, screen interactivity, and keyguard transitions. Normalize events in one Kotlin reducer shared by live tracking and historical reconciliation. Build app selection from the launcher intent query and resolve icons and labels on-device. Exclude the launcher, system surfaces such as Settings, and IScore itself. Use narrow package visibility via `<queries>` for launchable apps. Process transitions through excluded apps in memory because they can end an eligible session. [UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryEvents(long,long)), [UsageEvents event definitions](https://developer.android.com/reference/android/app/usage/UsageEvents.Event), [Package visibility](https://developer.android.com/training/package-visibility/declaring)

### Session rules

1. Reduce Android activity events to one inferred foreground package at a time. Coalesce same-package activity transitions and ignore a pause for an activity that is no longer the active candidate. Start at a trusted resume or a verified checkpoint. A pause or a different foreground app ends the interval at the event timestamp. Group matching activity events at the same timestamp before emitting a package transition.
2. Close or suspend attribution when the keyguard appears, the screen goes non-interactive, or multiple packages make the foreground ambiguous. Resume attribution once the reducer can identify the active package again. For a replay window that starts mid-session, seed from an earlier checkpoint or a bounded pre-roll of events. If the boundary cannot be established, leave that slice incomplete.
3. Use event wall-clock timestamps for history and `SystemClock.elapsedRealtime()` for an open timer’s display. When current state is established, anchor the display to the known elapsed part of the visit. Reset the live anchor and start a new ingest segment on a manual clock change or reboot. Never extend a session across an unverified gap.
4. Query a short overlapping window to handle late events. Replay deterministically from the preceding verified state, replace the affected recent output, and advance the checkpoint in the same Room transaction. Process the worker, dashboard refresh, and live-service writes through one repository writer so retries and concurrent refreshes cannot add the same time twice. The dashboard combines committed totals with one provisional contribution from the active visit beyond the committed watermark.

| Room data | Fields and purpose |
| --- | --- |
| `app_preferences` | Package ID, timer opt-in, optional daily goal, optional category override, and whether the app counts toward Brain Score. Use package IDs as identity and resolve display labels separately. Remove timer consent on package removal and require opt-in on reinstall. |
| `collection_windows` | Collection generation, consent and deletion boundaries, reporting zone, and recorded or unknown coverage intervals. Keep enough metadata to explain partial days and block accidental reimports. |
| `foreground_sessions` | Package ID, ingest segment, start/end instants, and debounced open marker. Keep recent closed sessions for reconciliation, with a proposed 30-day detail retention. Index by time and package. Keep the live state in memory with the minimal checkpoint needed for recovery. |
| `daily_usage` | Package ID and reporting date as the key, with duration, open count, latest observed use, and late-night duration. Retain daily aggregates for the long-term view until deletion. Compact finalized detail only after its daily aggregates have been committed. |
| `ingest_checkpoint` | Collection generation, cursor, prior package state, and recent per-package entry times within the debounce window. Commit with projections. Discard stale generation results after pause or deletion. |

Use a unique periodic WorkManager job for catch-up and refresh on app open. Reconcile recently completed reporting days and fill only recoverable history inside active collection windows. WorkManager timing is inexact, and Android keeps detailed usage events for only a few days. Offer a separate **Import recent activity** choice during setup for up to the preceding six days, with coverage determined by the events Android still has. A paused interval or a deleted date range stays excluded from future imports. Record an unknown interval when the device cannot establish coverage, even if the query returns no rows. [Android event history](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryEvents(long,long)), [WorkManager periodic requests](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest)

## Floating timer

### Setup and controls

1. Explain **Usage Access** and open `Settings.ACTION_USAGE_ACCESS_SETTINGS`. Recheck the grant through `AppOpsManager` on return. Show a setup state until collection is enabled.
2. Under **Settings → Floating timer**, show eligible installed apps with individual **Show timer** switches. When the user first enables one, explain **Display over other apps** and open `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`. Recheck `Settings.canDrawOverlays()` on return. A denied overlay grant leaves analytics available.
3. **Start floating timer** starts the monitoring service from the visible IScore screen. Post an ongoing service notification with **Stop timer** and provide the same action in Settings. On Android 13+, explain `POST_NOTIFICATIONS` so the user can enable the notification control. If they decline, Settings and Android’s Active apps control provide stop actions. Use `START_NOT_STICKY`. After a reboot, force-stop, or unexpected service termination, show **Start floating timer** again and keep the user’s per-app selections. Stopping the timer preserves analytics consent. [Notifications permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission), [Android foreground service stop controls](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping)
4. Recheck app selection, grants, device state, and service state before attaching or updating the window. Remove it on opt-out, loss of a required permission, a known app switch, screen-off, lock, ambiguity, or service stop. Cancel any in-flight update using the previous settings revision. End live monitoring when the final selected app is removed or a required permission is lost.

### Service and overlay behavior

- Use one small `TYPE_APPLICATION_OVERLAY` window with `WindowManager`. Start with a compact, non-focusable, read-only chip like `02:47` in a safe corner. Allow the user to choose a corner in Settings. Use content-sized bounds, preserve touches in the host app, and verify Android 12+ touch-through behavior on physical devices. Respect Android and app screens that hide overlays. [Window types](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY), [Overlay touch behavior](https://developer.android.com/about/versions/12/behavior-changes-all#untrusted-touch-events), [Window overlay restrictions](https://developer.android.com/reference/android/view/Window#setHideOverlayWindows(boolean))
- Poll recent events on a background dispatcher while the screen is interactive and unlocked, starting with a one-second interval for the prototype. Stop polling when the screen is off or locked and wake on supported screen/unlock signals. Update the visible clock from monotonic time about once a second. A display tick needs no database write or Android usage query. Change the chip’s session when the active package changes between selected apps.
- `UsageEvents` is a lifecycle event log. It can lag and may leave the focused surface ambiguous in split-screen, picture-in-picture, or during a system overlay. A live chip can remain visible until a switch is delivered. Hide it whenever the app can detect ambiguity or a failed refresh. Benchmark switch-away as well as switch-in on the release device matrix before promising supported behavior. Treat strict instant hiding on every Android device as a separate feasibility requirement. [UsageEvents event semantics](https://developer.android.com/reference/android/app/usage/UsageEvents.Event), [Android multi-resume behavior](https://developer.android.com/develop/ui/views/layout/support-multi-window-mode#multi-resume)
- Prototype a user-started foreground service with an ongoing notification. On Android 14+, verify that the `specialUse` type fits this function and, if used, declare `FOREGROUND_SERVICE_SPECIAL_USE` and `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. For a Google Play release, submit the foreground-service declaration and demo. Start from the visible activity because newer Android versions restrict background starts even for apps with the overlay grant. Keep analytics independently releasable if the timer cannot meet the device or distribution requirements. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use), [Android 15 background-start behavior](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-saw), [Google Play foreground service declaration](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)

## WHOOP-inspired interface

Use a dark, high-contrast dashboard with tabular numerals and the active Brain Score tier’s accent for selected data and controls. Goal overages use a labeled amber status. Start with one dominant metric and progressively expose context. Give IScore original typography, shapes, icons, and screen composition. Use words and symbols alongside color for trend direction and goal states. [WHOOP’s dashboard and trend navigation](https://support.whoop.com/s/article/Navigating-the-WHOOP-Mobile-App?language=en_US)

| Screen | Layout and interaction |
| --- | --- |
| **Today** | Date selector, large time total, and a horizontal usage-by-app strip. Follow with Brain Score, its tier graphic, and Social Media time. Show the day’s delta and ranked app rows with app icon, duration, and optional goal progress. Tap an app or the score to drill in. |
| **Trends** | Range selector with **7 days**, **30 days**, and **All history** for usage. Use bars for daily comparisons and a line for longer history. Selecting a day shows its total and leading apps. Include daily Social Media time and a seven-day Brain Score view. |
| **App detail** | App icon and time total above opens, last used, and rank. Follow with a usage chart and habit insights. Provide controls for category, Brain Score inclusion, daily goal, and **Show timer**. |
| **Settings** | Make **Analytics**, **Floating timer**, and **Delete usage history** easy to find. Show actionable service and permission states, including **Usage Access required**, **Overlay permission required**, and **Timer stopped**. |

Use Compose semantics for chart summaries and expose daily values as readable text. Test large system text, TalkBack, light system bars where applicable, and contrast for both charts and the chip. Keep the chip’s seconds tick out of automatic accessibility announcements.

## Offline and data deletion

- Omit `INTERNET` from the release manifest, including permission contributions from dependencies. Bundle visual assets and calculation logic. Use Room in app-private storage. Keep analytics, crash reporting, advertising, and remote configuration SDKs out of the dependency set.
- Set `android:allowBackup="false"` and exclude history and settings through the appropriate backup and data extraction rules, including device-to-device transfer where supported. Verify behavior on the supported Android versions and OEMs. Usage Access can expose activity from many apps, so keep raw events and package-level diagnostics out of release logs. [Android backup and device transfer rules](https://developer.android.com/identity/data/autobackup)
- **Pause analytics** closes the collection window and stops the live timer. The user can still read previously retained history. **Delete usage history** clears sessions, aggregates, cached charts, and ingest state and resets the import boundary. Cancel or invalidate pending work before it can restore deleted data. Settings and per-app timer preferences can remain, with live monitoring requiring an explicit restart.

## Desktop testing

1. Open the Android project in Android Studio, then use **Device Manager → Create Virtual Device** to make a Pixel emulator with a recent Android system image. Add an Android 10 (API 29) emulator to verify the proposed minimum. Select the virtual device and click **Run** to install and open the debug build. [Android Studio Device Manager](https://developer.android.com/studio/run/managing-avds), [Run apps on the emulator](https://developer.android.com/studio/run/emulator)
2. On the emulator, grant Usage Access and Display over other apps, then enable the timer for just one of two launchable test apps. Switch between them and verify that the timer follows the selected app and both apps accrue analytics. Repeat in airplane mode and exercise permission denial, app exclusion, and category overrides.
3. Run Gradle unit tests with synthetic usage durations to exercise all tier boundaries, midnight reset, the score floor, and changes to social classification and exclusion. Use Compose previews or debug fixtures to inspect all five tier graphics without waiting for hours of usage. Check the chart and score breakdown against the same known fixture values.
4. From the same desktop, connect an Android phone with USB debugging and click **Run** again to validate overlay behavior, switch latency, and battery use on hardware. [Run apps on a hardware device](https://developer.android.com/studio/run/device)

## Build order and acceptance checks

| Milestone | Deliverable and checks |
| --- | --- |
| 1. Device feasibility | Build a minimal picker and timer. Test at least a Pixel, a Samsung, and one device with stricter background management, plus an API 29 emulator and the current target API. Run at least 50 scripted switches per physical device across selected and unselected apps. Initial target is p95 show and hide within two seconds in supported full-screen use. Record worst-case carryover and any wrong-app display. Also test Home, recents, lock, permission dialogs, split-screen, PiP, rotation, and notification shade. Compare battery drain with the timer off and confirm polling stops on screen-off. Use these results to decide supported behavior before building the full UI. |
| 2. Analytics engine | Replay deterministic event fixtures and compare both Room totals and live state. Cover the 30-second boundary, same-package navigation, out-of-order events, midnight and 10 p.m. splits, daylight-saving changes, missing history, denied access, manual clock changes, and reboot. Verify repeated reconciliation produces identical rows and counts. Cover Brain Score’s thresholds, no-data behavior, and recomputation when preferences change. |
| 3. Dashboard and controls | Ship Today, Trends, App Detail, permissions, and timer selection. With apps A and B selected and C unselected, verify A and B get independent visits, C never starts a timer, and all three contribute to analytics after analytics consent. Revoke overlay permission and verify analytics keeps working. Deselect the visible app and confirm the chip closes immediately after the setting takes effect. Verify that each tier updates the app-wide accent, plays at its specified scroll and effect cadence, stops off-screen, and supports replay and a static reduced-motion state. |
| 4. Release validation | Test first run in airplane mode, worker retries, OS service stop, force-stop, reboot, package reinstall, large text, and TalkBack. Verify the score, categories, and tier graphics work offline. Delete history while a worker is running and confirm the data stays deleted after restart. Inspect the merged release manifest and verify backup exclusions. Confirm the timer’s foreground-service declaration before a Play release. |
