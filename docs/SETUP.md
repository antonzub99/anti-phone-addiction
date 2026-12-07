# Setup

How to build Curfew on your Mac and install it on your phone. No Android experience needed.

## One-time: Mac

You already have Android Studio, which brings the Android SDK and a suitable Java. The Makefile
points at both, so you don't need to open Android Studio.

The first build downloads Gradle and the libraries (a few hundred MB), so it takes a few minutes.
Later builds take seconds.

```sh
make test     # run the unit tests
make build    # build the APK (android/app/build/outputs/apk/debug/app-debug.apk)
```

## One-time: phone

1. **Enable developer options:** Settings → About phone → tap **Build number** 7 times.
2. **Enable USB debugging:** Settings → System → Developer options → **USB debugging** on.
3. Plug the phone into the Mac and tap **Allow** on the "Allow USB debugging?" prompt. Ticking
   "Always allow from this computer" saves you doing it again.
4. Check that the Mac sees it:
   ```sh
   make devices   # should list one device
   ```

Wireless works too: Developer options → **Wireless debugging** → *Pair device with pairing code*,
then on the Mac run `adb pair <ip:port>` followed by `adb connect <ip:port>`. The adb tool is at
`~/Library/Android/sdk/platform-tools/adb`.

## Install or update

```sh
make install-release   # the optimised build to use day to day
make install           # the debug build, for development
```

Re-run it after every update. Your settings, pairing and device admin are kept: both builds are
signed with the same key, so either installs over the other.

Switching between the debug and the release build turns blocking off once: Android drops an
app's accessibility access when it changes between debuggable and not. Curfew's home screen then
shows **Blocking is off**; switch it back on in Accessibility settings. Updating release over
release (or debug over debug) keeps it on. Installing with a different installer recorded (for example
`adb install -i com.android.vending`, then `make install-release`) has the same effect.

## Turn on blocking (first install only)

Android doesn't let sideloaded apps get accessibility access until you allow it:

1. Open Curfew once. The home screen shows **Blocking is off**.
2. Tap **Accessibility** → **Curfew**. If the switch is greyed out:
   1. Go back to Curfew and tap **App info**.
   2. Tap **⋮** (top right) → **Allow restricted settings**, and confirm with your PIN.
   3. Return to Accessibility → Curfew. The switch now works.
3. Turn **Use Curfew** on and accept the prompt.

## Protect Curfew (device admin)

On Curfew's home screen, tap **Protect** on the "Curfew can be force-stopped" card and confirm.
Android then greys out Curfew's Force stop button and won't uninstall it until you deactivate it
under Settings → Security & privacy → Device admin apps. Over adb instead:

```sh
adb shell dpm set-active-admin dev.curfew/.admin.AdminReceiver
```

Force-stopping Curfew switches blocking off until you turn the Accessibility switch off and on
again, so do this step.

## Pair your laptop (for emergency unlocks)

Do this before arming: pairing is only possible in setup mode.

```sh
make cli-install   # puts `curfew` on your PATH and installs qrencode
curfew pair        # saves a secret in your Keychain and shows a QR code
```

On the phone, tap **Scan code** on Curfew's **Pair your laptop** card and scan the QR code.

### Using an emergency unlock

1. On the block screen, tap **Emergency unlock**. You can also use **Emergency unlock** on Curfew's home screen.
2. Pick the group (or all locked groups) and tap **Get code**.
3. On the Mac, run the command shown, for example `curfew unlock K7QM2-FXA9P`. Add `-m 30` for 30 minutes; the default is 10, which you can change with `curfew config set default-minutes 15`.
4. Type the 12-character answer on the phone.

You get 3 a week (Monday to Sunday); you can change the number under **Settings**. Settings stay locked during an unlock.

## Notification access

With notification silencing on (the default), the home screen asks for notification access:
tap **Allow** and switch Curfew on. Locked apps' notifications then wait until the lock ends.
You can switch silencing off under **Settings**.

## Bank mode (for banking apps that refuse to run with Curfew on)

Some banking apps, UBS among them, won't run while Curfew's blocking is on. With the phone
connected over USB, run once:

```sh
make grant
```

Then tap **Bank mode → Start** on Curfew's home screen. Blocking switches off for 5 minutes, so
you can open the banking app, and comes back on by itself (or tap **Turn blocking back on** in
the notification). Locked apps aren't blocked during those minutes. Each use shows in Stats.

The permission survives updates, but not uninstalling: run `make grant` again after a reinstall.

## Pauses

For holidays or days off, open **Pauses** → **Add pause** and pick the days. Once armed, a pause
must be booked at least a day ahead. You can cancel or end it at any time, but a cancelled
pause can only be re-booked with a day's notice again.

## Arm it

While you set things up, Curfew is in **setup mode**: changes apply immediately. When your
schedule and groups are right, tap **Arm Curfew** on the home screen. From then on:

- settings can't be changed during a lock;
- changes only take effect at the next midnight (the home screen shows pending changes, which you can discard outside a lock);
- the only way back to setup mode is to deactivate the device admin and uninstall.

Don't turn on Android's **Advanced Protection** mode. It switches off accessibility access for apps
like this one.

## Try it

1. In Curfew, open **Schedule** and set a wake time a few minutes ago.
2. Open **Groups → Social → Choose apps** and tick an app you have installed.
3. Open that app. The block screen should cover it straight away, with a countdown.
4. Put the schedule back afterwards.

## Troubleshooting

- **The block screen doesn't appear:** check that the home screen no longer shows "Blocking is off".
  If the service was switched off (for example by an Android update), turn it on again under Accessibility.
- **Logs:** run `make logs` while the phone is connected.
