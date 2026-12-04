# OWLF Time Log — notes for Claude

- The whole web app is the single file `index.html` (vanilla JS, no bundler). Keep it that way.
- `__APP_VERSION__` and `__BUILD_ID__` in index.html are replaced by `scripts/build-www.mjs` for the Android build — never replace them by hand.
- Pushing to `main` builds the APK (`.github/workflows/build-apk.yml`) and refreshes the `apk-latest` release; the app checks that release to detect updates.
- When you change behaviour, bump `version` in package.json.
- Planner data (S.plan blocks / S.projects) syncs through Firestore with per-item `updated` merge: call `touchP(item)` after changing any block/project.
- Paused work sessions live in `S.active['wp_<planId>']`; running ones in `S.active['w_<type>']`.
- Exercise goal (from `S.exRuleFrom`): training day = finish the planned routine (formal workout), rest day = 100 core snack reps (`exTarget`). Use `exDayHit(dateKey)`; never compare `exTotal` to a target. Older days keep the old rule.
- Recorded times can be edited later via `showTimeEditor(dateKey)` (daily report → "Edit recorded times"); work sessions store `start`/`ts` (ISO). The Stop dialog's 🔧 uses `window._stopOv` to override start/end.
- Tabs (left→right): Plan(0) Work(1) Life(2) Exercise(3) Reports(4). `goTab(i)` uses these indexes; page width is 20% of #page-container.
- Plan blocks (`S.plan`) have `cat` = work | life | exercise (missing = work) and `sub` for life/exercise. Only work blocks feed the estimate stats (`isWorkB`). Exercise blocks auto-complete from the matching workout / rest-day core goal (`planSyncExercise`).
- Plan tab optimiser = `planInsights(date)`; track record = `renderPlanHistory()` (reuses `teEntries` from the time editor).
- Alerts: every `sendNotif(..., tag)` is tracked; take it down with `clearNotif(tag)` the moment its reason ends, and add new tags to `reconcileNotifs()`. Native alerts expire after 15 min by default (`timeout` param). Native side: `OwlfN.cancel({tag})`, `OwlfN.cancelReminder({id})`.
- Progression (Exercise tab → "Progress & overload"): `pgNext(exId)` = double progression target, `pgTrend(exId)` = up/flat/plateau/down from estimated 1RM, `pgWeekly()` = hard sets per muscle per week, deload state in `S.pgDeload`. Per-lift `repMin/repMax/step` live on the exercise-library entry.
- Plan blocks have an opt-in `alarm` flag (🔔 button on each row, `planToggleAlarm(id)`). Native alarms (`scheduleNativeAlarms`) only schedule blocks with `alarm`; the browser equivalent is `checkPlanAlarms()` (uses synced `alarmFired` = date+pStart). The workday template is `PLAN_TEMPLATE` / `showTemplateModal()` (Plan tab → 🗓 Template); commute is a life sub-kind.
- "Progress & overload" card collapses via `togglePgCard()` (state in localStorage `owlf_pg_collapsed`).
- Android self-update (see `checkForUpdate`): the release body carries `Build:` (commit) and `Native:` (hash of native/, icons, capacitor config and dependencies, from `scripts/native-hash.mjs`; the APK embeds the same hash as `R.string.owlf_native_hash`). Same native hash = web-only change → the app silently downloads `owlf-web.html` (release asset) via `OwlfN.applyWeb` and Capacitor serves it from filesDir (`Updater.java`); a hot page must call `OwlfN.webOk()` on boot or the next launch rolls back. Different native hash = one-tap APK download/install (`OwlfN.installApk`). No manual version bump is needed for native changes. Pushes to `claude/**` branches only compile-check; just `main` publishes the release.
- Workflow preference (owner): never create branches — commit and push directly to `main`.
