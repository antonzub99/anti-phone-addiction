# Curfew — v1 spec

> "Curfew" is a working name. Rename freely.

A lightweight Android app that blocks chosen apps and websites during lock windows tied to your wake and sleep times. The lock is deliberately hard to override: an emergency unlock needs your laptop, and you get a limited number of them each week.

Target: a single Google Pixel 10 on Android 17, installed as a sideloaded APK. It is not distributed through Google Play.

---

## 1. Goals and non-goals

**Goals**
- Block app groups during the first X minutes after waking and the last Y minutes before sleep. You set the wake and sleep times for each weekday.
- Make overriding the lock inconvenient and rare. Undoing the whole setup takes deliberate, planned effort.
- Almost no battery use: no polling, no always-on service, no wakelocks.
- Everything stays on the phone. No account, no backend, no analytics, no `INTERNET` permission.

**Non-goals (v1)**
- Daily time budgets. Android's Digital Wellbeing covers these.
- Fixed clock-time windows such as "YouTube 14:00–16:00". Windows are relative to wake and sleep times only.
- Browsers other than Chrome, and the built-in browsers inside other apps.
- Defending against Safe Mode, factory resets or `adb`.
- Any device other than the one it's installed on.

---

## 2. Concepts

| Term | Meaning |
|---|---|
| **Day schedule** | A wake time and a sleep time, assigned to one or more weekdays. Works like an alarm card in the Clock app. |
| **Group** | A named set of apps (package names) and websites (domains), plus its own lock rules. |
| **Lock window** | A time span during which a group is blocked. It is calculated from the day schedule and the group's rules. |
| **Emergency unlock** | Temporarily lifts the lock on one group (or all groups). It needs a response code from the laptop CLI and counts against the weekly cap. |
| **Pause** | A vacation or day-off span, booked ahead of time, during which nothing is locked. |
| **Armed** | The state after first-time setup. Before arming, every change takes effect immediately. After arming, the edit rules in §4 apply. |
| **Tamper event** | A logged attempt to get around the protection. |

---

## 3. Schedule model

### 3.1 Day schedules
- The UI is a list of cards, like the Clock app's alarms. Each card has a **wake time**, a **sleep time** and weekday chips (Mon–Sun).
- Each weekday belongs to at most one card. Selecting a weekday on one card removes it from any other card.
- A weekday without a card has no schedule, so nothing is locked on that day.
- If the sleep time is the same as or earlier than the wake time, sleep is on the **next calendar day**. For example, Sat wake 10:30 and sleep 01:30 means sleep at 01:30 on Sunday. That night belongs to **Saturday's** schedule.
- Validation: the wake and sleep times must differ, so the awake span is always under 24 hours.

### 3.2 Group lock rules
Each group has:
- `morningMinutes`: lock for this many minutes after waking. 0 turns the morning window off.
- `eveningMinutes`: lock from this many minutes before sleep, then through the night until the next wake time. 0 turns the evening and night lock off.
- `morningDays` and `eveningDays`: which weekdays each window applies on. Each is a set of weekday chips, all selected by default. Clearing Sunday from `morningDays` means "no lock on Sunday mornings".
- `apps`: package names, picked from a list of installed apps.
- `domains`: e.g. `instagram.com` and `x.com`. These also cover subdomains.

### 3.3 Calculating the windows
For a schedule day `D`, with wake time `W` and sleep time `S` (on `D` or `D+1`, as in §3.1), and a group `G`:

```
morning = [W, W + G.morningMinutes)       if D.weekday ∈ G.morningDays
evening = [S − G.eveningMinutes, W′)      if D.weekday ∈ G.eveningDays
```

- `W′` is the next day's wake time, so the night between sleep and waking is locked too. With the evening and the next morning both on, the lock runs continuously from `S − eveningMinutes` until `W′ + morningMinutes`. If the next day has no schedule, `W′ = S` and the evening lock ends at sleep.
- The night belongs to the evening rule. Clearing Friday from `eveningDays` frees Friday evening and night; clearing Sunday from `morningDays` still locks Saturday night until Sunday's wake time.

- If the two windows overlap, they merge, so the whole day is locked.
- A group is **locked at time t** when t falls inside a window from yesterday's or today's schedule day, and:
  - no pause covers t, and
  - no active emergency unlock exists for G (or for all groups).
- Windows are converted to exact points in time when they're calculated. Once a window has started, its end time is **fixed** (see §7).

---

## 4. Rules for editing settings

These apply once the app is armed:
1. You can only edit settings while **no group is locked**. During a window, every edit screen is read-only and shows a "Locked until HH:MM" banner.
2. Every edit becomes a **pending change** that takes effect at the **next local midnight**. That midnight is pinned as an exact moment when the edit is made, so switching time zones afterwards can't bring it forward. A window already running at that moment keeps its fixed end time.
3. The home screen shows pending changes ("2 changes take effect tomorrow"). You can discard them before they apply.
4. This covers schedules, groups, the weekly cap and the notification-silencing switch.
5. Pauses have their own rules (§6).

Before arming, all edits apply immediately, so you can set the app up and try it out. Arming is a one-way action with a confirmation step. The only way back to unarmed is reinstalling (§9.3).

---

## 5. Enforcement

### 5.1 Accessibility service (the core of the app)
- It listens for `TYPE_WINDOW_STATE_CHANGED` events from every app. It subscribes to `TYPE_WINDOW_CONTENT_CHANGED` at runtime, and only while Chrome or Settings is in front during a lock. Most app switches cost one event and a set lookup.
- **Foreground app:** the event's window must be an app window (`TYPE_APPLICATION`). Overlays don't count: the keyboard, the shade, and Android System Intelligence's suggestions (`com.google.android.as.oss`) while typing. If the window isn't listed yet, the topmost app window is checked 200 ms later. Curfew's own screens count as foreground.
- When a blocked app comes to the foreground, it opens the **block screen** (§5.3).
- **Chrome:** it reads the address bar (`com.android.chrome:id/url_bar`), extracts the host, and matches it against the domains of locked groups. A host matches when it equals the domain or ends with `.` followed by the domain. The address bar is read on every app switch, and at most every 300 ms while the page changes; it's skipped while the bar is being edited. On a match, the service goes Back in Chrome, then shows the block screen. Chrome, Beta, Dev and Canary are covered.
- **Window boundaries:** at every window start and end, an exact alarm owned by the service re-checks the app in the foreground. It counts in elapsed time and doesn't wake the phone. This matters when Instagram is already open as a window starts.
- No foreground service and no polling. The service sleeps until an event arrives.

### 5.2 Device Admin
- A `DeviceAdminReceiver` that requests no policies. Its only job is to stop the app being uninstalled: you must deactivate admin rights first.
- `onDisableRequested` returns a warning message, and `onDisabled` logs a tamper event.
- **Also needed against Force stop.** On the Pixel (Android 17), force-stopping the app unbinds the accessibility service, and Android doesn't rebind it until the service is switched off and on again. Force stop outside a window therefore silently disables blocking for every later window. Android greys out Force stop for an active device admin, so this closes the gap. Verified on the phone: Force stop (and Archive) are greyed out, and `pm uninstall` fails with `DELETE_FAILED_DEVICE_POLICY_MANAGER`.

### 5.3 Block screen
- A full-screen activity that is kept out of Recents and doesn't animate in.
- It shows the group name, "Locked until **HH:MM**" with a live countdown, "Attempt N today", and a **Go home** button.
- A small, low-contrast **Emergency unlock** link shows "N of M left this week". It leads to §8. It is hidden when no laptop is paired.
- The back gesture also goes home.

### 5.4 Blocked Settings screens (during lock windows only, best effort)
- This app's **App info** page, which blocks Force stop and Clear storage.
- **Date & time** settings.
- **This app's page in Accessibility settings**, where its on/off switch is. Settings → Accessibility → Curfew, however you reach it, including through Settings search. The rest of the Accessibility settings stay usable.
- Detection matches the page's visible text against the Settings app's own string resources (so it works in any language), walking the node tree. `findAccessibilityNodeInfosByText` can't be used: it doesn't search Compose screens, and much of Settings on Android 17 is Compose. Markers:
  - App info / storage: "Curfew" plus `force_stop` or `clear_user_data_text`.
  - Accessibility page: `accessibility_service_primary_switch_title` ("Use Curfew") or the service description.
  - Date & time: any of `date_time_auto`, `zone_auto_title`, `location_time_zone_detection_toggle_title`, `time_notifications_summary`. Which of these show depends on the page's state.
- This may need adjusting after Android updates. Opening one of these screens goes Back, then Home, with a toast; going Back first means reopening Settings doesn't land on the same page. Tamper events are logged from M5.
- **Not blocked:** the Device Admin settings. Deactivating Device Admin on its own doesn't stop enforcement (see §9.2).

### 5.5 Notification silencing (on by default, can be switched off)
- A `NotificationListenerService` that, while a group is locked, **snoozes** that group's apps' notifications until the window ends. Snoozed rather than cancelled, so you still see the DMs afterwards.
- Ongoing notifications (music, calls, navigation) are left alone. Groups that are emergency-unlocked aren't silenced, but notifications already snoozed stay snoozed until the lock's end.
- It sweeps the shade when the state changes and at every lock boundary (its own listener alarm), so a lock that starts with notifications showing silences them too.
- Needs notification access (Settings → Notification read, reply & control), which the home screen asks for while silencing is on. Over adb: `cmd notification allow_listener dev.curfew/dev.curfew.notify.NotificationSilencer`.
- The switch and the weekly cap live on the **Settings** screen and follow the §4 edit rules.

### 5.6 Bank mode
- Some banking apps (UBS among them) refuse to run while an accessibility service from outside the Play Store is switched on. Marking Curfew as installed by the Play Store, or as an accessibility tool, didn't satisfy UBS.
- **Bank mode** (home screen) switches Curfew's accessibility service off for **5 minutes**, then back on. It's allowed at any time, including during a lock. The time limit is the only guard: locked apps aren't blocked while it runs.
- It is recorded first (`bank` in the state, and a `BANK_MODE` event), so the blocker's `onUnbind` doesn't log it as tampering or post "Blocking is off". It shows in Stats but doesn't break the streak.
- Switching the service back on needs `WRITE_SECURE_SETTINGS`, granted once over adb (`make grant`; it survives updates but not uninstalling). The end is an exact `ELAPSED_REALTIME_WAKEUP` alarm to a receiver, so it fires even if Curfew's process has died. A notification counts down and has a "Turn blocking back on" button. After a reboot, a boot receiver ends any bank mode that was running.
- If switching back on fails (the permission is missing), the "Blocking is off" notification appears instead.
- Force-stopping Curfew (possible once device admin is removed) cancels the end alarm. So whenever Curfew's process starts, it ends a bank mode whose time is up.
- Known limits: the end can be deferred if Curfew's battery setting is "Restricted". A manual clock change during bank mode isn't logged, because the clock receiver lives in the service. Frozen locks still hold.

---

## 6. Pause (vacation and days off)
- It is a span of whole days: a start date and an end date, both inclusive. Its start and end are pinned as instants (local midnights) when it's booked, so a later time-zone change can't move it.
- Once armed, its first midnight must be **at least 24 hours away** when it's booked (on a Sunday afternoon, Tuesday is the first day you can pick), and it can only be booked while nothing is locked. In setup mode it can start today.
- Lock windows are clipped by the pause: a lock running when a pause starts ends at the pause's start.
- There's no limit on length or frequency.
- **Cancelling** a pause (or ending a running one) applies immediately and is allowed at any time, because it makes the lock stricter.
- Home shows "Paused through <last day>" while one runs. Booking uses a date-range picker that only offers allowed days. Cancelling or ending asks for confirmation first, because once armed it can't be re-booked without a day's notice.
- It applies to all groups.
- Sick days are not pauses. They go through an emergency unlock (§8) covering "All groups" for a long duration.

---

## 7. Time handling and clock tampering
- **Time source:** `SystemClock.currentNetworkTimeClock()` when the phone has network time, otherwise the phone's own clock. If no network time is available, the phone's clock is trusted (your decision).
- **Fixed windows:** when a window starts, the app records its end as both a wall-clock time and a `SystemClock.elapsedRealtime()` deadline. While that window runs, the elapsed-time deadline wins until the next reboot, so moving the clock forward doesn't end the lock.
- **`ACTION_TIME_CHANGED` during a window:** logs a tamper event and keeps the elapsed-time deadline.
- **`ACTION_TIMEZONE_CHANGED`:** the running window keeps its end time. Future windows are recalculated in the new time zone, so real travel just works.
- **After a reboot:** windows are recalculated from the trusted time. A running frozen lock uses its wall-clock end until the first check after the reboot, which re-pins it to the new boot's elapsed time. The service is rebound by the system after boot, and its alarm is planned again when it connects.

---

## 8. Emergency unlock (needs the laptop)

### 8.1 Pairing (once, during setup)
1. On the Mac, `curfew pair` generates a random 256-bit secret and stores it in the macOS Keychain. It prints a QR code in the terminal containing `curfew://pair?v=1&k=<base32 secret>`.
2. The phone scans it with Google's code-scanner module (`play-services-code-scanner`), which runs inside Google Play services and needs no camera permission. The library's `INTERNET` and `ACCESS_NETWORK_STATE` permissions (only for Google's usage logging) are removed from the manifest, so Curfew still has no network access.
3. The phone imports the secret into the **Android Keystore** as a key that can't be exported. The app never shows or exports it again.
4. Pairing only happens during setup (the home screen offers it only before arming). Re-pairing means reinstalling (§9.3). Arming without a paired laptop warns that there will be no emergency unlocks.

### 8.2 Unlock flow
1. On the phone, open **Emergency unlock**, from the block screen or from home. Pick a group or **All groups**.
   - This is refused if the weekly cap is used up.
   - It is refused if the chosen group isn't currently locked.
   - The block screen links here with "Emergency unlock · N of M left this week", preselecting its group.
   - The challenge is for the group chosen when it was issued. If that group's lock ends before the response is entered, nothing is unlocked and no weekly unlock is used.
2. The phone generates a 48-bit random nonce and shows it as a 10-character Crockford base32 challenge, e.g. `K7QM2-FXA9P`. The challenge is valid for **5 minutes**.
3. On the Mac, run `curfew unlock K7QM2-FXA9P [--minutes N]`. N defaults to **10**, which you can change with `curfew config set default-minutes N`. The allowed range is 1 to 1440.
4. The CLI prints a 12-character response:
   ```
   response = base32( minutes:uint16be ‖ trunc40( HMAC-SHA256(secret, "curfew-v1" ‖ nonce ‖ minutes:uint16be) ) )
   ```
5. You type the response into the phone. The phone recomputes the HMAC with the Keystore key.
   - The nonce works only once.
   - Three wrong entries cancel the challenge, and you need a new one.
   - The challenge lives only on the unlock screen; leaving it means starting over.
6. On success, the chosen group (or all groups) unlocks for N minutes. This uses one of the weekly unlocks and is logged.
   - The unlock's end is pinned like a frozen lock (§7): changing the clock can't stretch it.
   - An unlock opens apps and sites only. Settings stay read-only and the protective Settings pages (§5.4) stay guarded until the scheduled lock ends, so an unlock can't be used to switch Curfew off.
   - Home shows the group as "Emergency unlock until HH:MM".

### 8.3 Weekly cap
- The default is **3** per week. A week runs from Monday 00:00 to Sunday 24:00, local time.
- A use is counted only when an unlock succeeds.
- The cap can be changed on the Settings screen (0 to 14), under the §4 edit rules (pending until the next day). 0 switches emergency unlocks off.
- Unused unlocks don't carry over to the next week.

### 8.4 The CLI (`cli/curfew`)
- Python 3, standard library only, so it runs on the Python that comes with Xcode Command Line Tools.
- `qrencode` from Homebrew is used only by `pair`, which refuses to run without it (before saving anything).
- Commands:
  - `pair [--force]`
  - `unlock <challenge> [--minutes N]`
  - `config get|set default-minutes N`
- The secret lives in the Keychain (service `curfew-unlock`, account `curfew`), and settings in `~/.config/curfew/config.json`.
- `make cli-install` links it into Homebrew's `bin` and installs `qrencode`. `make test` also runs its tests.
- Test vectors (`testvectors/unlock.json`) are shared between the Kotlin and Python implementations so the two can't drift apart.

---

## 9. Tamper resistance and its limits

### 9.1 Covered
- **Uninstalling:** needs Device Admin deactivated first.
- **Force stop and clear storage:** this app's App info page is blocked during windows.
- **Turning off the accessibility service:** this app's Accessibility page is blocked during windows. Outside windows it can be turned off freely.
- **Changing the clock or time zone:** handled as in §7.
- **Editing the schedule mid-window:** edits are read-only during windows, and changes are delayed to the next day.

### 9.2 Known gaps (accepted)
- **The accessibility service being turned off by other means**: outside a window and then left off, through an Android update resetting it, or by detection missing the screen (§5.4 is best effort). In every case:
  - The service's `onUnbind` posts a persistent notification ("Protection is OFF") and logs a tamper event.
  - That breaks the current streak, and it shows in the stats.
  - The home screen shows a red banner until the service is turned back on.
- **Deactivating Device Admin** isn't blocked. It's logged the same way, but on its own it doesn't remove enforcement.
- **Safe Mode, factory resets, `adb`, and Chrome Custom Tabs** or other built-in browsers.

### 9.3 Recovery (lost laptop or a broken setup)
1. Outside a window, deactivate Device Admin and uninstall the app.
2. Reinstall it and set it up again, which includes pairing a new laptop.

All data is lost, including stats and the cap count. That is intentional.

---

## 10. Stats
All stats are stored on the phone and kept for **90 days**.

- **Today:** blocked attempts, total and per group and per app or domain.
- **Emergency unlocks:** today, this week (against the cap), this month, and all-time within the 90 days.
- **Streak:** consecutive days with no emergency unlocks and no tamper events.
- **Attempts by hour of day:** a bar chart over the last 7 or 30 days.
- **Bank mode:** uses this week (§5.6). Not a tamper event.
- **Tamper log:** clock or time-zone changes, blocked Settings screens, accessibility turned off, Device Admin deactivated.
  - Clock and time-zone changes count only when made by hand (automatic time or time zone off) during a lock, so network time syncs and travel don't.
  - "Accessibility turned off" is logged from the service's `onUnbind`, which also posts the persistent "Blocking is off" notification (§9.2).
- The same blocked target shown twice within 3 seconds (a Chrome page re-check) counts once.
- The streak can't be longer than the days since Curfew was installed.

---

## 11. Screens
1. **Setup checklist** (until armed; Home shows "Finish setting up · N of 3 steps done"):
   1. Turn on blocking: Accessibility, with the "Allow restricted settings" instructions.
   2. Protect Curfew: Device Admin.
   3. Notifications: permission for the "Blocking is off" alert, and notification access if silencing is on.
   4. Pair your laptop (optional).
   5. Check your schedule and groups.
   6. Arm, with a warning if steps 1–3 aren't done or no laptop is paired.
   - Each step shows a ✓ when done and is re-checked whenever the screen comes back.
2. **Home:**
   - Each group's status: locked or unlocked, and the next change.
   - Today's attempts, unlocks left this week, the streak.
   - Pending changes and any warning banners.
3. **Schedule:** alarm-style cards with wake and sleep times and weekday chips.
4. **Groups:** a list of groups. Each group's editor has:
   - name, apps picker, domains
   - morning and evening minutes
   - morning and evening weekday chips
5. **Pause:** create, view or cancel pauses.
6. **Emergency unlock:** pick the group, then the challenge, then enter the response.
7. **Stats:** the content of §10.
8. **Settings:**
   - weekly cap, notification silencing
   - permission status
   - about and recovery instructions

---

## 12. Data model
- **DataStore (`state.json`, serialised with kotlinx.serialization):** `AppState`
  - `active: Config { schedules[], groups[], weeklyCap, silenceNotifications }`
  - `pending: Config?` with `pendingFromEpochMilli` (the midnight it applies, as an instant)
  - `armed: Boolean`
  - `frozen[]: { group snapshot, endEpochMilli, endElapsedMillis, bootCount }`. The group is a snapshot, so a group edited or deleted mid-window stays locked. Elapsed time is trusted within the same boot; after a reboot the wall-clock end is used until the lock is re-pinned to the new boot (§7). Locks are only frozen once armed, so setup-mode edits apply immediately (§4).
  - `unlocks[]: { groupId (null = all groups), endEpochMilli, endElapsedMillis, bootCount }`: active emergency unlocks, pinned like frozen locks.
  - `unlockHistory[]`: when each unlock was granted (epoch millis), for the weekly cap. Kept for 90 days.
  - `pauses[]: { id, startEpochMilli, endEpochMilli }`
  - Version 0.1's `config.json` is migrated into `active` on first start.
- **`events.log`** (stats, §10): one tab-separated line per event, `epochMillis  type  groupId  target`, appended as events happen. Types: `BLOCKED_APP`, `BLOCKED_SITE`, `SETTINGS_PAGE_BLOCKED`, `CLOCK_CHANGED`, `TIME_ZONE_CHANGED`, `BLOCKING_SWITCHED_OFF`, `ADMIN_DEACTIVATED`.
  - A plain file instead of Room: a few thousand short lines at most, with no extra dependencies.
  - All file access runs on one background thread.
  - Reading drops lines older than 90 days, or lines it can't parse, and rewrites the file.
  - Unlock counts come from `unlockHistory` in `state.json`.

---

## 13. Tech stack
- **Language and build:** Kotlin 2.x, Gradle (Kotlin DSL) with a version catalog, AGP current stable.
- **Target:** minSdk, targetSdk and compileSdk all set to Android 17's API level. It only has to run on this one phone.
- **UI:** Jetpack Compose with Material 3 and dynamic colour from the wallpaper. Navigation 3 for Compose.
- **State:** ViewModel and StateFlow, with coroutines.
- **Storage:** DataStore for state; a plain append-only file for the stats log (§12).
- **Dependency injection:** wiring by hand, no Hilt or Koin, which keeps the APK small.
- **QR scanning:** Google Play services code scanner.
- **Release build:** R8 minify and shrink; about 3.6 MB, against 38 MB for the debug build. Built with `make release`, installed with `make install-release`.
  - It is signed with the same key as debug builds (`~/.android/debug.keystore`), so it installs over a debug build in place.
  - A new key would force an uninstall, which loses the laptop pairing (Keystore), the device admin and all settings.
  - Fine for a personal sideloaded app: the key only gates who can install updates over it.
  - Verified on the Pixel: release over release keeps everything. Going from debug to release (or back) keeps state, pairing, device admin and notification access, but Android clears the accessibility service once, without calling `onUnbind`; Home's "Blocking is off" card catches it.
- **Install:** `./gradlew installRelease` over `adb`, or USB debugging. Installing through `adb` also avoids the restrictions on sideloaded installs.
- **Permissions:**
  - `BIND_ACCESSIBILITY_SERVICE`, `BIND_DEVICE_ADMIN`, `BIND_NOTIFICATION_LISTENER_SERVICE`
  - A `<queries>` filter for launcher apps (enough for the app picker; no `QUERY_ALL_PACKAGES`), `USE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, `POST_NOTIFICATIONS`
  - No `INTERNET`.

**Battery budget:** event-driven only. No foreground service, no WorkManager polling, no wakelocks; exact alarms fire only at window boundaries and at midnight. Target: under 1% a day, as shown in Settings → Battery.

---

## 14. Repository layout
```
android/        Gradle project (app module)
cli/curfew      Python CLI (pair / unlock / config)
docs/SPEC.md    this file
docs/SETUP.md   step-by-step install guide for a first-time Android developer
testvectors/    shared HMAC/encoding vectors used by Kotlin + Python tests
```

---

## 15. Testing
- **Unit tests in plain Kotlin:**
  - window calculation, including sleep after midnight, overlapping windows and skipped days
  - pending-change application, pauses, the weekly cap and weeks rolling over
  - frozen windows across clock and time-zone changes
  - the unlock protocol, checked against the shared test vectors
- **Python tests:** the CLI against the same test vectors.
- **Manual checks on the Pixel:** a checklist in `docs/SETUP.md`.

---

## 16. Milestones
1. **M1, core:** project skeleton, schedule and group model, window engine with tests, accessibility blocking of apps, block screen.
2. **M2, safeguards:** Device Admin, edit rules (pending config, arming), clock and time-zone handling, blocked Settings screens. Done, together with Chrome domain blocking from M4.
3. **M3, unlock:** CLI, pairing, the unlock flow, the weekly cap. Done.
4. **M4, extras:** notification silencing, pauses. Done, with a Settings screen for the weekly cap and silencing.
5. **M5, polish:** stats screen, setup checklist, tamper logging and the "Blocking is off" notification, `SETUP.md`, a release build. Done.

---

## 17. Defaults chosen without explicit confirmation
- The weekly cap defaults to 3.
- An emergency unlock lasts at most 1440 minutes; "All groups" is available for sick days.
- A pause must be created at least 24 hours ahead; cancelling one is immediate.
- Pending changes apply at the next local midnight.
- A challenge is valid for 5 minutes and allows 3 wrong attempts.
- Notification silencing snoozes until the window ends, rather than cancelling.
- Stats are kept for 90 days.
