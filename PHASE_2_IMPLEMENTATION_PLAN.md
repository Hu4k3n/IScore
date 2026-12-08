# IScore Phase 2 implementation plan

> Historical scoring proposal. See the [refactor plan’s behavior baseline](REFACTOR_IMPLEMENTATION_PLAN.md#behavior-to-preserve) for the calculation used by the app.

Phase 2 uses the daily device-wide digital well-being calculation as **Brain Score**. Each eligible app has an **App Balance Score**. Both use one editable daily screen-time budget, defaulting to **150 minutes (2 hours 30 minutes)**. Recent usage determines how the budget is divided. Overnight usage contributes more to the scores than daytime usage.

The Android app is branded IScore and uses `com.reelcounter` internally. The [Phase 1 implementation plan](IMPLEMENTATION_PLAN.md) describes the original Brain Score calculation. Phase 2 uses its saved eligibility and category rules for the new Brain Score. Per-app goals, usage analytics, and the floating timer continue to use their Phase 1 behavior.

## 1. Extend usage data

Room schema v1 already stores timestamped foreground sessions. The repository compacts sessions whose end is more than 30 days old. Its long-term daily rows store total duration and a **10 p.m.–midnight** late-night bucket for App Detail. Phase 2 needs a different bucket covering **11 p.m.–6 a.m.** [Room schema](app/src/main/java/com/reelcounter/data/UsageDatabase.kt), [repository](app/src/main/java/com/reelcounter/data/UsageRepository.kt), [usage reducer](app/src/main/java/com/reelcounter/analytics/Usage.kt)

1. Extend the existing usage projection to calculate the Phase 2 overnight duration for each package and day. Split at midnight, 6 a.m., and 11 p.m. in IScore’s saved reporting time zone. Measure elapsed time from instants so daylight-saving transitions use the actual duration of each interval.
2. Store the Phase 2 overnight duration separately. Use a nullable field or an equivalent explicit state so an unknown split stays distinguishable from zero overnight use. Use the same projection for committed and provisional usage. Apply the cap after combining all slices for an app and day.
3. Calculate `effective minutes = min(1440, daytime minutes + 1.5 × overnight minutes)` per app per day. Keep the raw durations for allocation and usage displays.
4. Reuse `DayCoverage`. Show **Estimate** if coverage is partial and there is usable measured scoring data. A complete day with confirmed zero eligible use scores **50**. A missing day, a partial day with no measured eligible use, and a day without an eligible app or usable split show **Insufficient data**. An estimate reflects measured usage and any splits that can be established.

## 2. Allocate and save daily targets

Add **Daily screen-time target** in Settings. Validate a positive value in minutes and initialize it to 150. Apply the same eligible app population to allocation and scoring. Reuse Phase 1’s system-surface exclusions, exclude pure utilities by default, and let users choose whether to include work apps. Phase 1 currently has Social Media and Other categories. Phase 2 needs Social, General, and Hobbies for scoring, plus an eligibility rule for work and utility apps. Work eligibility is independent of the score multiplier. [Current categories](app/src/main/java/com/reelcounter/analytics/Score.kt), [installed-app filtering](app/src/main/java/com/reelcounter/data/AndroidUsage.kt)

1. Take the 14 calendar days preceding the scoring date. Sum **raw** foreground minutes from completed days with reliable coverage, using the scoring date’s eligible apps and scoring categories. Skip days with missing or partial coverage. Keep confirmed zero-use days in the window.
2. Split the budget among eligible categories in proportion to their raw usage. Within each category, split its target among eligible apps in proportion to their raw usage there. For example, a 40% Social, 40% Hobbies, and 20% General split gives **60, 60, and 30 minutes** on a 150-minute budget.
3. Give eligible categories and apps without reliable usage a small positive starting weight at their respective allocation steps. Use equal weights when an entire group has no reliable usage. Normalize the allocations to the full budget and keep fractional targets internally. Display rounding is independent of the engine.
4. Save one immutable target snapshot per scoring date before publishing scores for that date. Save the total budget, included package IDs, categories, per-app targets, global penalty setting, and scoring rules version. Read these values for subsequent refreshes. Apply budget, inclusion, category, and penalty edits on the next reporting day. A newly discovered app enters scoring on the next day with its own positive target.

## 3. Implement the scoring engine

Keep this logic in pure Kotlin under `analytics`. Input consists of one day’s measured usage and coverage, that day’s saved targets, and the prior day’s saved target and usable effective minutes for each app. The allocation looks back 14 days. The baseline looks back one day.

### App Balance Score

Start at **50** on the first scoring day and whenever yesterday had confirmed zero use, lacked a saved target, or lacked reliable effective usage. Otherwise, let `x = yesterday’s effective minutes / yesterday’s saved app target` and `r = x × exp(1 − x)`.

| Yesterday’s usage | Today’s baseline |
| --- | --- |
| At or below yesterday’s target | `50 + 15 × r` |
| Above yesterday’s target | `35 + 30 × r` |

For today, let `x = today’s effective minutes / today’s saved app target` and `r = x × exp(1 − x)`. Use the piecewise App Balance Score below.

| Today’s usage | App Balance Score |
| --- | --- |
| At or below target | `baseline + (100 − baseline) × r` |
| Above target | `20 + (100 − 20) × r^(2 × category multiplier)` |

The score reaches **100** at the target. Above target it approaches a floor of **20**, with base decay exponent **2.0** before category adjustment.

| Scoring category | Multiplier | Decay exponent |
| --- | ---: | ---: |
| Social | 2.0× | 4.0 |
| General | 1.0× | 2.0 |
| Hobbies | 0.5× | 1.0 |

### Brain Score

1. Include eligible apps with positive effective usage. Weight each App Balance Score by `category multiplier × effective minutes` and calculate the weighted average.
2. If any included app exceeds its target, use `0.75 × weighted average + 0.25 × lowest over-target app score`. At-target and below-target apps participate in the weighted average. With no over-target app, use the weighted average. On a confirmed zero-use day with an eligible app population, use **50**.
3. The optional global penalty defaults to **off**. When on and the sum of included apps’ effective minutes exceeds the daily budget, multiply the device score by `sqrt(daily budget / total effective minutes)`.
4. Keep full precision through the final calculation and round the device result to the nearest integer, with ties rounding up. Display it out of 100.

Apply the Brain Score tier to the rounded score. The neutral reading of 50 belongs to the middle tier.

| Brain Score | Tier |
| --- | --- |
| 90–100 | Touching Grass |
| 70–89 | Casual Scroller |
| 45–69 | Feed Regular |
| 30–44 | One More Scroll |
| 0–29 | Chronically Online |

### Phase 2 product rules and the mathematical reference

The plan takes the app curve and category parameters from the [mathematical specification](digital_wellbeing_score_equations.md). The rules below follow the Phase 2 product brief.

| Rule | Phase 2 implementation plan | Mathematical specification |
| --- | --- | --- |
| Yesterday’s baseline | Confirmed zero gives **50**. Positive use through target uses `50 + 15 × r`. Above target uses `35 + 30 × r`. Divide by yesterday’s saved target. | After day one, `35 + 30 × r` for all ratios. Confirmed zero gives **35**. |
| Device app weight | Positive usage only, weighted by `category multiplier × effective minutes`. | `category multiplier × max(effective minutes, 10)` for all tracked apps. |
| Device spillover | Apply the 25% blend only when an app exceeds its target. Use the minimum score among over-target apps. | Apply the 25% blend to the minimum score across all tracked apps. |
| Global penalty | Use the editable **150-minute** default budget and leave the penalty off by default. | Apply the same square-root penalty above the budget, with **180 minutes** as the reference default. |

The plan uses the reference’s Ricker curve and a fixed peak of 100. The alternative beta curve, score-based carryover, and optional peak ceiling drag are outside this release.

## 4. Migrate history and integrate the screens

| Work item | Implementation |
| --- | --- |
| Room upgrade | Add a non-destructive migration from schema v1 for the overnight duration, score preferences, and daily target snapshots. Preserve existing daily rows, sessions, coverage, consent, and user preferences. Extend the repository’s serialized writer and use transactions for target creation and history deletion. |
| Historical backfill | Reconstruct overnight totals from retained sessions when they reconcile with the stored raw duration for the package and date. Compare at the coverage boundaries and avoid counting overlapping intervals twice. Leave unsupported splits unknown. Reliable older raw totals can still inform allocation. Generate backfill targets in date order using only earlier dates and an explicitly versioned policy. Run before session compaction can delete the input, and make retries idempotent. |
| Today, Trends, and score details | Show one device-wide Brain Score. Use the new tiers for the existing illustrations and theme accent. Show the daily budget, total effective minutes, and coverage state on Today. Plot the same readings in Trends and show the contributing App Balance Scores in the score details. Use saved targets for historical dates. |
| App Detail | Add App Balance Score with effective minutes and the corresponding saved app target. Show the same date and coverage state as the device score where applicable. Explain overnight weighting if effective time differs from the tracked foreground duration. |
| Settings | Add the daily budget, work inclusion, and optional global penalty. Explain when changes take effect. Keep app scoring preferences separate from analytics consent and timer opt-in. |
| Delete usage history | Clear overnight aggregates, score snapshots, and projections within the existing deletion flow. Use the collection generation and import boundary to prevent a refresh or backfill retry from restoring deleted scores or usage. |

## 5. Build order and acceptance checks

1. Add the usage projection and migration. Verify the retained-session backfill against v1 fixtures.
2. Add target allocation and persistence. Verify that each eligible app receives a positive saved target across refreshes and date changes.
3. Add the pure Kotlin scoring engine and run the app and device scoring fixtures below.
4. Wire Today, App Detail, and Settings. Verify a clean install and an upgrade with existing history.

| Check | Expected result |
| --- | --- |
| 150-minute allocation | All eligible targets are positive and their sum is 150 minutes within numeric tolerance. Partial days contribute no allocation history. Today’s usage and settings edits leave today’s snapshot fixed. Edits take effect on the next reporting date. |
| Overnight weighting | 45 daytime minutes plus 10 overnight minutes gives **60 effective minutes**. Test 11 p.m., midnight, 6 a.m., daylight-saving boundaries, the 1,440-minute cap, and consistency between live and committed usage. |
| Yesterday’s baseline | Confirmed zero, missing or unreliable usage, and a missing prior target give **50**. Half of yesterday’s saved target gives about **62.37** and exactly at target gives **65**, even when today’s target differs. |
| App score and aggregation | Today exactly at target gives **100** in every category. At twice the target, scores descend from Hobbies to General to Social. Unused apps have zero device weight. A brief below-target app contributes to the average without entering the over-target adjustment, even if it has the lowest app score. Confirmed zero eligible use gives a device score of **50**. |
| End-to-end example | Instagram (Social), Kindle (Hobbies), and Browser (General) have targets of **60, 60, and 30** and effective use of **120, 60, and 30** minutes, respectively. Their scores are approximately **43.444, 100, and 100** and their weights are **240, 30, and 30**. The blended device score is approximately **51.927**, which displays as **52/100** with the penalty off. With the penalty on at a 150-minute budget, the unrounded result is approximately **43.887** and displays as **44/100**. |
| Migration and coverage | Historical usage and preferences survive the upgrade. Backfill uses reconcilable sessions. A partial day with measured eligible use shows **Estimate**. Missing or unusable data shows **Insufficient data**. Permission loss, deletion during backfill, and retries preserve the expected score state. |

## Implementation defaults

- **Allocation starting weights.** For a category or app with no reliable usage, seed its allocation step with 1% of the smallest positive usage in its group, capped at one minute. With no usage in an entire group, divide evenly.
- **Classification.** Phase 2 uses the built-in social package list and defaults other apps to General. A short list of known utility packages starts excluded. Users can classify any app as Personal, Work, or Utility and choose a scoring category in App Detail.
- **Historical settings.** Dates without a Phase 2 settings revision use the 150-minute default, default classification, and disabled work inclusion and global penalty. For past dates, backfill infers the app population from install dates and recorded usage. Saved snapshots use scoring rules version 1.
