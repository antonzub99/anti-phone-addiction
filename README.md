# Curfew

A lightweight Android app that blocks chosen apps and websites during the first hours after you wake up and the last hours before you sleep. Unlike Android's built-in app timers, it's designed to be hard to override.

- **Schedule tied to your day:** you set wake and sleep times per weekday, like alarms in the Clock app. Each app group locks from Y minutes before sleep, through the night, until X minutes after waking.
- **A full-screen block screen** covers a blocked app, with a countdown until it unlocks.
- **Battery-friendly:** it only wakes up when you switch apps. No background polling and no always-on service.
- **Private:** no account, no network access, and all data stays on the phone.

The full design is in [docs/SPEC.md](docs/SPEC.md).

## Status

All 5 milestones done: schedule engine, app groups, app blocking, Chrome website blocking, Device Admin protection, edit rules (arming, changes apply the next day), clock-tamper protection, blocking of the Settings pages that would switch Curfew off, emergency unlocks that need a code from your laptop (3 a week), notification silencing during locks, pauses for days off, stats (attempts, unlocks, streak, when the urges hit, tamper log) and a setup checklist.

## Build and install

See [docs/SETUP.md](docs/SETUP.md). In short:

```sh
make test      # unit tests
make install-release   # build and install on a phone connected over USB debugging
```

Requires Android 17 (API 37). Built with Kotlin and Jetpack Compose.
