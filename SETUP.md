# Setting up Not Wearable

The watch app alone brings notifications, calls and music. The iPhone app is optional and adds health data, workouts with maps, weather, calendar and widgets.

## What you get

| Works over Bluetooth | Does not work |
|---|---|
| Notifications from every iPhone app | ECG, blood pressure, sleep stages and blood oxygen: Samsung keeps those to its own app |
| Calls: start, answer and talk on the watch | Keypad tones during a call, such as for phone menus |
| Replying to and starting iMessages and texts | Emergency calls from the watch: use the iPhone |
| Music: track, play/pause, skip, volume | Galaxy Wearable features such as installing a mobile plan |
| Camera remote, iPhone battery level and charging | |
| Selected display, battery and button settings and seven-day watch battery history, with the iPhone app | Per-app battery usage and sleeping-app management |
| Reconnecting by itself | |
| Steps, distance, floors, heart rate and sleep times, with the iPhone app; the iPhone's and the watch's steps counted once | |
| Water, food, breathing, mood, medication and cycle logging, with the iPhone app | |
| Health alerts, bedtime reminder and daily goals on the watch | |
| Watch battery, steps and training widgets, with the iPhone app | |
| Workouts with GPS, maps, graphs, splits and records | Uploading to Strava by itself: export a workout as GPX and upload that |
| Weather for several cities, calendar and reminders on the watch, with the iPhone app | |
| Running plans, music transfer, quick replies and sound mode, with the iPhone app | |
| Find the iPhone from the watch, and the watch from the iPhone | |
| Do Not Disturb and sound mode on the watch following an iPhone Focus | Starting an iPhone Focus from the watch |
| Live view of the iPhone's camera | Opening the camera while the iPhone is locked: you tap a notification first |

Apps on the watch use the watch's own Wi-Fi or LTE for internet, not the iPhone's connection.

## Connect Galaxy Buds to your iPhone

1. Pair the earbuds in **Settings → Bluetooth** and open their case near the iPhone. Open **Not Wearable → Buds**, allow Bluetooth, then tap **Choose Earbuds**.
2. Choose your pair, starting with the entry marked **Connected to iPhone**, if present. If several entries have the same name, close the other cases. Open **Manage Earbuds** and approve another identity only when it belongs to your pair.
   The iPhone uses its own link to the earbuds when it has one. Otherwise your Galaxy Watch sends each change and disconnects again at once, and the page says **Controlled through your watch**. iPhone 17 and newer need the watch, because iOS hides the earbuds' settings connection on them. Keep the watch near the earbuds, and the earbuds out of their case.
   Without a watch, if the page says **Battery only**: disconnect the earbuds from other devices. In the iPhone's **Settings → Bluetooth**, forget them, put them in the open case, hold the button on the case for more than 3 seconds until the light flashes, and pair them again. Play something through them, then tap **Manage Earbuds → Search Again**.
3. On Buds4 Pro, select **Active noise cancelling**, **Ambient sound**, then **Off**. Listen for each change. **Command sent** means Not Wearable handed the frame to Bluetooth. If it stalls or shows **Battery only**, share the log from **Buds → About earbuds → Diagnostics**. Close and reopen the case to check reconnection.
4. Settings show what this iPhone last sent. For a switch marked **Not set**, choose **On** or **Off**. The first gesture change previews all the values in the shared command before you send it. Open **Media controls** to set single, double or triple pinch and swipe individually.

On Buds4 Pro (firmware R640XXU0AZD2), noise cancelling sent from a Galaxy Watch and ambient sound sent from a Mac were heard while music kept playing from an iPhone. Adaptive and the other controls remain untested in Not Wearable. Pinna reports iPhone control on Buds3 Pro. Buds2 Pro reports are mixed, Buds FE and Buds3 FE are reported as battery only, and other models are untested. Battery levels show **Unknown** in the Buds tab and **–** on the Live Activity and widgets when there is no reliable reading. **Adjust sound to fit**, under **Sound quality and effects**, is available on Buds4 and Buds4 Pro and is untested in Not Wearable. Its command comes from another project’s reading of Samsung’s app. Custom EQ and seamless connection remain unavailable on the Buds4 family. See the [protocol credits in the README](README.md#credits).

### Control Galaxy Buds from your Galaxy Watch

1. Set up Not Wearable on both the watch and iPhone, and choose the earbuds in the iPhone app as above. Once the iPhone sends the selected pair to the watch, open **Buds** in Not Wearable on the watch.
2. Swipe through your watch tiles and add **Buds**. The tile shows the batteries and lets you tap a noise mode. Tap the name for the full screen, with the other settings your model supports and **Find my earbuds**. **Now Playing** also has a button that switches between noise cancelling and ambient sound.
3. **Buds battery** and **Now playing** can be added to watch faces with room for them. **Buds** is also in the watch's list of apps, so you can set a watch button to open it.
4. **Sent** means the command was handed to Bluetooth. Check the sound on the earbuds. After the iPhone has sent your pair to the watch once, the controls also work while the iPhone is away. If the watch can't find the earbuds, take them out of the case and tap again. A dash marks an unavailable battery reading.

### Buds battery on the Lock Screen and Dynamic Island

1. In **Shortcuts → Automation**, tap **+**, choose **Bluetooth**, then choose the Galaxy Buds.
2. Select **Run Immediately** and tap **Next**. Add Not Wearable’s **Show Buds Battery** action and save.
3. Connect the Buds to trigger the automation. The action waits up to 10 seconds for a battery reading from the saved Buds. Broadcast-only models may show battery in Not Wearable without supporting the connection this action needs.

iOS requires the automation for background starts. Not Wearable can start the activity when the Buds connect while the app is open. Enable Live Activities for Not Wearable in iPhone Settings. Choose **Hide after a few seconds** or **Keep while connected** in **Buds → Battery & Live Activity**. iOS decides how to present the alert.

### Widgets, controls and presets

- Add **Buds Battery** in the widget picker. It has small and medium Home Screen sizes and a circular Lock Screen size. The widgets use the last saved reading and need a working app group shared by Not Wearable and its widget extension.
- On iOS 18 or later, open Control Center, enter edit mode and add **Buds Noise Cancelling**, **Buds Ambient Sound**, or **Switch Buds Noise Control**. Switch uses the last noise setting Not Wearable sent.
- In **Buds → Presets**, tap **+** to add a preset. Tap the preset to apply it, use the pencil to edit or rename it, or tap **Edit** to reorder and delete. In Shortcuts use **Apply Buds Preset**. In **Settings → Focus → [your Focus] → Add Filter → Watch and Buds**, select a preset to apply when the Focus starts. A connection and a compatible Buds model are required to send the settings.

### Battery alerts and Last Seen

Enable **Low Battery Notifications** in **Buds → Battery & Live Activity** and allow notifications. Each earbud alerts once at 20% or lower and can alert again after charging above 30%. **Battery History** shows seven days of readings kept on this iPhone.

To save the last place, enable **Buds → Last Seen → Remember the Last Place** and allow location with Precise Location on. **While Using** works when Not Wearable is open. **Always** can also save a place when iOS wakes Not Wearable for Bluetooth. Only the last place is saved, on this iPhone and outside backups. Turning Last Seen off erases it.

For a Bluetooth-free preview in a debug build, use the launch arguments `-demo buds`.

## 1. Set up the watch with your Android phone

Skip this if the watch already shows a watch face.

1. Set up the watch in Galaxy Wearable.
2. On the watch, connect to your Wi-Fi and sign in to your Google account.

Then **turn off Bluetooth on the Android phone**, and keep it off while you pair the iPhone. The watch can't be seen by the iPhone while it is connected to another phone. Don't press Reset or Disconnect in Galaxy Wearable: that can erase the watch.

## 2. Install the app on the watch

Download this project (**Code > Download ZIP** on GitHub) and unpack it. Put `NotWearable.apk` from the [releases page](https://github.com/ham0uda01/not-wearable/releases/latest) in the same folder, or build it with `./build-watch.sh` on a Mac. The computer also needs `adb`, from Google's [platform-tools](https://developer.android.com/tools/releases/platform-tools) or Android Studio.

On Windows, run this command in PowerShell from the project folder.

```powershell
powershell -ExecutionPolicy Bypass -File .\install-watch.ps1
```

On macOS, run this command in Terminal from the project folder.

```sh
./install-watch.sh
```

Updates are on the watch under **Settings > Software Update**.

It says what to tap on the watch, installs `NotWearable.apk`, allows Bluetooth, notifications and calls, and exempts the app from battery saving.

Then check Samsung's own list on the watch: **Settings > Battery > More battery settings > Sleeping apps**. Not Wearable must not be in it.

### Optional watch settings permissions

The installers grant two permissions on the watch so the iPhone app can change supported rows in **Display**, **Battery**, and **Buttons and Gestures**. Android grants broader access than Not Wearable uses. Not Wearable accepts only a fixed list of settings and allowed values, and the watch reads each requested change back.

- **Modify system settings** (`WRITE_SETTINGS`) lets an app change public system settings. Not Wearable uses it for brightness, adaptive brightness, and screen timeout.
- **Write secure settings** (`WRITE_SECURE_SETTINGS`) is an ADB grant that lets an app change protected Android settings, including global settings. Not Wearable uses it for supported Always On Display, wake, last-app, battery, button, and gesture controls.

To install without these grants, add `-SkipWatchSettingsPermissions` to the PowerShell command or `--skip-watch-settings-permissions` to the macOS command. These options skip the grants. To take away access already given, reconnect the watch with ADB and run these commands.

```sh
adb shell cmd appops set com.notwearable.app WRITE_SETTINGS deny
adb shell pm revoke com.notwearable.app android.permission.WRITE_SECURE_SETTINGS
```

If several devices are attached, use `adb -s WATCH_ADDRESS shell …` with the watch address shown by `adb devices`. The pages still work after revocation. They say which access is missing and point you to settings on the watch. Running either installer without the skip option can grant access again.

## 3. Pair the iPhone

1. On the watch, in Not Wearable: **Get Started**, then **Connect**, then **Start Pairing**. Wait for "Ready to Pair".
2. On the iPhone: **Settings > Bluetooth**, tap **Not Wearable**, then **Pair**. Allow notifications if it asks.
3. Tap the **ⓘ** next to Not Wearable and turn on **Share System Notifications**. For replies, contacts and recent calls on the watch, turn on **Sync Contacts** and **Show Notifications** there too, if your iPhone lists them.
4. For calls, tap the watch in that Bluetooth list once more. After pairing the iPhone may list it as **Galaxy Watch** instead of Not Wearable. The iPhone drops calls from the watch now and then (out of range, a restart) and only reconnects them when you tap it there again. The watch tells you when that happens. Until then, calls still ring on the watch, but answering takes the call on the iPhone.

Test it with the iPhone locked: send yourself a message, then have someone call you.

## 4. Record health data

On your iPhone, open Not Wearable and go to **Summary**. Tap **Turn On** on **Health Recording Is Off**. If the watch needs permissions, finish in Not Wearable's **Health** screen on the watch. Tap the watch notification if one appears. You can also open Not Wearable on the watch, tap **Health**, and turn on **Record Health**.

Recording starts after you turn it on and resumes after a restart or app update. It collects new data from Wear OS. The watch keeps up to 30 days for the iPhone to collect. ECG, blood pressure and sleep stages are unavailable in Not Wearable. The watch can report time asleep.

Open **Summary > Health Sync** to see recording status, missing permissions, recording problems, the latest record of each type, records waiting, last sync and Apple Health export. Tap **Sync Now** to try again. If you see **No record yet**, wear the watch and move around. Readings arrive in batches. Older watch apps can still send records. Update the watch app to see health sync details and turn recording on from the iPhone.

**Health Measurement** is under **Watch > Health** on iPhone and **Health** on the watch. The watch saves the settings and confirms changes to the iPhone. Choose the data to record. Steps and distance use the watch's normal all-day counts. Switching a type off stops new records of that type and keeps its history.

**Automatic** is the default. It uses the heart rate readings the watch already takes. **Every 5 Minutes**, **Every 10 Minutes**, and **Every 30 Minutes** try for one new reading and release the sensor after a valid reading or 25 seconds. **Continuous** keeps the wake-up sensor active and saves at most one valid reading a minute. More frequent readings use more battery. Scheduled measurement pauses off the wrist, while charging, in battery saver, and while Not Wearable prepares or records a workout.

Scheduled modes use a health foreground service with background heart rate permission. Timed readings use wake-up alarms when available and hold the CPU awake only for the short reading. Android can delay alarms in deep idle. If Android blocks a start from the iPhone, open Not Wearable on the watch. Continuous needs a wake-up heart rate sensor so it can run without keeping the CPU awake.

**Open Samsung Health Settings** opens Samsung's settings on the watch when supported. From iPhone, tap the notification on the watch. If the settings page closes right away or can't open, the shortcut opens Samsung Health and asks you to choose **Settings** there. These controls only change Not Wearable's recording.

### Stress estimate

Open **Health > Stress** on the watch. Tap **Measure Now** and sit still for one minute. Keep the watch snug. Readings with movement or low beat quality are dropped. **Learning your normal** appears until there are at least six good readings across three previous days. The score compares the measured RMSSD with your baseline from the previous two weeks. It is a wellness estimate, not Samsung's score or medical advice.

Turn on **Scheduled Stress** there if you want background readings. It uses your chosen 5-, 10- or 30-minute schedule. **Continuous** attempts a still window every five minutes. **Automatic** has no scheduled IBI readings. The optical sensor can run for a full minute during these windows, which uses more battery. It pauses under the same conditions as your heart rate schedule. **Measure in Samsung Health** opens Samsung's own measurement.

The iPhone **Summary** has **Stress estimate** with day, week and month charts. It shows measured SDNN even while the watch learns your baseline. To export SDNN as heart rate variability, turn on **Save SDNN to Apple Health** on that page and grant write access.

The standard watch build works without Samsung's SDK and explains that IBI is unavailable. For a local development build, download **Samsung Health Sensor SDK 1.4.1** from the [Samsung Developer portal](https://developer.samsung.com/health/sensor/process.html). Put `samsung-health-sensor-api.aar` in `app/libs/` and add `-PincludeSamsungSensor=true` to the Gradle build when you are ready to build. The library stays local under [Samsung's SDK licence](https://developer.samsung.com/health/sensor/sdk-license-partner-service-agreement.html). For SDK target 34, allow Sensors and background sensor access on the watch. Distribution with the SDK requires Samsung approval for the package and signing certificate.

Water, food and breathing: in **Health**, open **Water, Food, Breathing**. Tap to add a glass, pick a meal and its calories, or start a breathing exercise (the screen stays on and the watch taps gently while it runs). **Undo** takes back the last entry, also from Apple Health. Targets and the size of a glass are set there too. Everything is kept on the watch and sent to the iPhone when it is near.

Goals and the week: in **Health**, open **Daily Goals** to set the energy and active-minute goals, and **This Week** for your workouts next to last week's. The energy includes what your body uses at rest. Active minutes are walking or running at 100 steps a minute or more, counted from your steps, so cycling and strength training don't add to them. The step goal is set on the iPhone.

Mood: in **Health**, open **Water, Food, Breathing**, then **Mood**. Pick how you feel and, if you like, why. The history is on the iPhone under **Mood** (update both apps for it). To save check-ins to Apple Health, turn on **Save to Apple Health** there (iOS 18 or newer).

Bedtime: in **Health**, open **Bedtime**, turn on the reminder and pick the time and days. The watch doesn't buzz while it is off your wrist or if you're asleep already; to know the latter, **Record health** has to be on.

For workouts, open the **Workout** app on the watch, pick one and press start. Outdoor ones wait for GPS first. They work without the iPhone nearby and move over when it's back.

For a running plan, open **Workouts** in the iPhone app, tap the plans button at the top and pick one. It moves to the watch, where it sits at the top of the **Workout** app, and works from then on without the iPhone. A session counts when you reach its last step. The plans are general suggestions: if you have a health condition, ask a doctor first.

## 5. The iPhone app (optional)

It shows the watch's battery, status and health data. **Summary > Workouts** shows the three latest workouts with their maps. Tap **See All** for the full log, sport filters, weekly chart, records, routes and running plans. It saves steps, distance, floors, heart rate, sleep and workouts to Apple Health, and has widgets for the Home Screen and Lock Screen.

### Install it the first time

You need a computer for this, once. It works the way Galaxios does.

1. Install [Impactor](https://github.com/claration/impactor/releases), a free and open-source app for Windows, Mac and Linux. On Windows it also needs iTunes, for Apple's drivers.
2. Download `NotWearable.ipa` from the [releases page](https://github.com/ham0uda01/not-wearable/releases/latest).
3. Connect the iPhone with a cable, unlock it and tap **Trust**.
4. In Impactor, sign in with your Apple ID and open `NotWearable.ipa`. **Tick Auto Refresh**, leave the other options as they are, and install it. If it says an **Application Group** is not available, click **OK**, go back and install again.
5. On the iPhone, turn on **Settings > Privacy & Security > Developer Mode** and restart when asked. Then allow your Apple ID under **Settings > General > VPN & Device Management**.

With a free Apple ID, Apple lets an app run for 7 days. Auto Refresh renews it when the iPhone is connected to the computer and Impactor is running. Your data stays either way. You can have 3 such apps at a time.

**Is this too hard, or do you want a more secure way to install the app?** [Contact me](https://github.com/ham0uda01/not-wearable/issues/new).

### Update it without the computer

[SideStore](https://sidestore.io) installs and renews apps on the iPhone itself. It counts as one of the 3 apps. You need the computer once, to put SideStore on the iPhone. Galaxios tried these steps on 11 December 2026 with SideStore 0.7.0-alpha and iOS 27.2. They haven't been repeated with Not Wearable, and parts may change.

**1. Let the iPhone reach itself.** SideStore used LocalDevVPN for this, which Apple removed from the App Store in December 2026. If you had it before, you can download it again from your purchases. Otherwise the free app **Clash** does the same with a small module. You don't need a server or a profile.

1. Install [Clash](https://apps.apple.com/app/id6794257189) from the App Store. Open **Profile Center > Modules > Add Module > Link** and add this. It only sends the address 10.7.0.1 back to your iPhone:
   ```
   https://raw.githubusercontent.com/barismd/BariStore/97f58e12318322518e6c894f1d70522975bb38e8/docs/loopback.sgmodule
   ```
2. Switch the module on, leave the mode on **Rule**, tap **START** and allow the VPN. It has to run whenever SideStore installs or renews something, and the iPhone has to be on Wi-Fi.

**2. Install SideStore.** Download its `.ipa` from [sidestore.io](https://sidestore.io) and install it with Impactor, like Not Wearable above. Then, in Impactor's **Utilities**, turn on **Use Remote Pairing (17.4+)** and choose **Install Pairing** for SideStore. Allow SideStore under **VPN & Device Management** on the iPhone and open it.

**3. Connect it.** In SideStore, under **Settings > Connection Config**, turn **Use Local VPN** off, enter the Device IP `10.7.0.1` and the RemotePair Port `49152`, and tap **Confirm**. Close SideStore in the app switcher and open it again. **Settings > Health Check** should now be green. If the iPhone isn't reachable, restart it and start Clash again.

**4. Sign in** with the **same Apple ID** as in Impactor, so that it updates the Not Wearable you have.

- **If you get error 503**, Apple is refusing the name SideStore gives itself ([known problem](https://github.com/SideStore/SideStore/issues/1745)). Under **Settings > User Customizations**, turn **On-Device Anisette** off. Under **Anisette Client Configuration**, enter the two lines below and tap **Save Overrides**. Then tap **Reset adi.pb**, keep the header customizations, choose **jkcoxson** under **Settings > Anisette Servers**, restart SideStore and sign in again. That server belongs to the developer of LocalDevVPN, not to Apple. Apple then lists a MacBook Pro among your devices: leave it there.
  ```
  <MacBookPro13,3> <Mac OS X;26.6;25F84> <com.apple.AuthKit/1 (com.apple.akd/1.0)>
  ```
  ```
  akd/1.0 CFNetwork/811.5.4 Darwin/16.7.0
  ```
- **It asks to revoke the old certificate.** With a free Apple ID it has to. Apps you installed with Impactor or AltServer may stop opening until you install them again, and this can't be undone.
- **Then tap Revoke and Resign Now.** SideStore closes. Open it again and sign in once more: it signs you out the first time after this.

**5. Add Not Wearable.** Under **Sources**, add `https://raw.githubusercontent.com/ham0uda01/not-wearable/main/apps.json` and install Not Wearable from there. If it asks about extensions, choose **Keep App Extensions (Register App ID for Each Extension)**: that's the widget.

**6. Let it renew by itself.** SideStore has a **Background Refresh** switch, but Galaxios never saw it do anything. A daily shortcut does work. In the iPhone's **Shortcuts** app (these are the steps on iOS 27), tap **+**, then **Edit**, and add these actions in this order:

1. **Start Clash**
2. **Wait**, set to 10 seconds
3. **Refresh All Apps**, the one from SideStore. Tap the arrow next to it and turn **Show When Run** off.

Tap play once to try it. Then add **Automation > Time of Day** to the same shortcut, with a time when the iPhone is at home on Wi-Fi and **Repeat** on **Every Day**. Leave **Automation** on. On older iOS versions, make the shortcut first and then run it from the **Automation** tab, with **Run Immediately**. You can see every run under **Settings > View Refresh Attempts** in SideStore.

**From then on**, SideStore shows new versions under **My Apps**, where you tap **Update**. Both apps start again at 7 days with every daily run, so a missed night doesn't matter. Don't use Impactor for these apps any more: it would sign them with another certificate. To turn its **Auto Refresh** off, click its icon in the taskbar or menu bar, then **Auto-Refresh Apps > the app > Forget App**, for both apps.


If **Apple Health** can't be turned on afterwards, Apple hasn't allowed it for your copy yet. Installing Not Wearable with Impactor first, as above, takes care of that.

### Set it up

1. Open Not Wearable, allow Bluetooth, and turn on **Apple Health** at the bottom of the **Summary** tab. Allow everything it lists, also what it wants to read. If you turned it on before, Health asks once more, for what is new.
2. Add the widget: hold the Home Screen, tap **Edit > Add Widget** and search for Not Wearable.
3. The **Watch** tab shows the watch name and battery with a fixed clock illustration. The **Notifications**, **Sound**, **Display** and **Find** shortcuts sit above the settings. Open **Weather and Calendar** there and turn on what you want on the watch: **Weather** and **Calendar and Reminders**. With Weather on, **Cities** lets you search for up to five more places, put them in order and remove them. They follow where you are, and on the watch you move between them with the arrows on the weather screen. Allow notifications under **iPhone Alerts**, for Find iPhone and the battery and goal alerts. Your daily step goal is under **Health**, and shows on the watch. Weather sends your location, rounded to about a kilometre, to Open-Meteo.com.
4. To have the watch follow a Focus, go to **Settings > Focus**, choose a Focus, and tap **Add Filter > Watch and Buds**. Pick a sound mode or enable Do Not Disturb. When the Focus ends, the last sound mode returns if you haven't changed it in the meantime. The watch can’t start an iPhone Focus. To find the watch, open **Watch > Find My Watch** to ring it; turn on **Remember the Last Place** there to see on a map where it was last connected. With location **While Using the App** the place is saved only while Not Wearable is open; **Always** also saves it when the watch connects or goes away with Not Wearable closed. Keep **Precise Location** on. A watch that is away can't be located live. You can also say "Find my watch with Not Wearable" to Siri, or add the control in Control Centre (iOS 18 and newer).

Don't swipe the app away in the app switcher: iOS then stops it from updating in the background until you open it again.

### Apple Health and Fitness

Open **Summary > Apple Health** in Not Wearable to see write access, the last save, and errors for each type. To change a permission, open Apple **Health**, tap your profile, then **Apps and Services > Not Wearable**. Newly allowed types catch up from the data Not Wearable still has. **Save Past Data Again** retries that history with the original sync identifiers. If Health is locked, the app keeps the data and retries when the iPhone unlocks or Not Wearable comes to the front. Recent readings from a replaced watch stay available for export for up to 30 days.

| Data | Apple Health | Fitness |
|---|---|---|
| Steps, walking and running distance, flights climbed | Saved as activity samples | Which counts appear depends on Fitness and the device |
| Heart rate and time asleep | Saved as heart rate and sleep | Available in Health |
| Workouts | Saved with distance, climb, routes, and estimated workout energy when available and allowed | Workouts and routes can appear in Fitness. Associated active energy contributes to Move |
| Water, food energy, breathing | Saved as water, dietary energy, and mindful minutes | Available in Health |
| Mood and measured SDNN | Optional State of Mind on iOS 18 or newer, and optional heart rate variability | Available in Health |

Daily total calories include energy burned at rest and stay in Not Wearable. To save estimated **Active Energy** outside workouts, enable **Estimate Daily Active Energy**. The estimate subtracts about 1 kcal per kilogram per hour from each usable watch interval, using your weight in Health or 70 kg if it is unavailable. Intervals overlapping a workout are skipped, and a late workout clears overlapping Not Wearable estimates before its energy is saved. Apple decides whether these standalone estimates affect the Move ring on your device. Stress scores, RMSSD, ECG, blood pressure, and sleep stages aren't sent to Apple Health. Menstrual flow has its own **Save Flow to Health** setting in Cycle Tracking.

Apple Health keeps step samples from both devices and prioritizes overlapping counts by source. Not Wearable uses Health's combined total or the watch's own count if it is higher. Tap **Steps** in Summary to see the source breakdown. To prefer the watch, open **Health > Steps > Data Sources & Access > Edit** and move Not Wearable up. The same source order control is available for walking and running distance and flights climbed. [Apple’s data source guide](https://support.apple.com/en-us/108779)

## Using the watch with your Android phone too

On the watch, in Not Wearable, tap **Switch to Android**. The iPhone stays connected but goes quiet: no notifications, Not Wearable call screens or music from it. **Switch to iPhone** brings them back at once, without pairing. The Not Wearable tile has the same button.

The Android phone connects through Galaxy Wearable as usual. The switch doesn't turn that connection on or off.

## On the watch

- **Display, battery, buttons and gestures:** Open the corresponding page under **Watch** on iPhone. Controls appear when the watch reports a supported value and Not Wearable has the required permission. For **Set on the watch**, tap the watch notification or follow the path shown on iPhone. Use the watch's own settings for power saving, font size, app assignments and other unsupported controls. Power saving can limit health tracking and may affect the link to the iPhone.
- **Watch battery:** The watch keeps up to seven days of readings collected while Not Wearable monitors it. **Learning your usage** appears until it has enough unplugged history to estimate time left. The estimate can change as your usage changes.
- **Tiles:** swipe left from the watch face and add Activity, Today, Now Playing, Buds, Rest Timer, Medical Info or iPhone.
- **Watch face:** steps, heart rate, the iPhone's battery, the weather and the next event can be shown on faces with room for them.
- **The iPhone's battery:** at the top of Not Wearable, on the iPhone tile and on the watch face, with a bolt while it charges. The watch asks the iPhone app whether it is charging when you open Not Wearable or the tile. Without the iPhone app it can only tell from the level going up, so the bolt comes a few minutes late.
- **Choose which apps notify the watch.** On iPhone, open **Watch > Notifications > App Notifications**. Tap **Add App** to choose a built-in Apple app or search the App Store. Choose **Buzz**, **Silent** or **Off** before the first notification. **Only Apps I Choose** sets **New Apps** to **Off**.
- **Block or forget an app.** Swipe left and tap **Remove**. **Block on Watch** keeps the app under **Blocked**. **Remove from List** clears its settings, including read-aloud. The app returns on its next notification with the **New Apps** choice. Apps with notifications turned off in iPhone Settings cannot notify the watch. Live calls use the separate call settings. You can also change app modes in **Settings > Notifications > Apps** on the watch.
- **Vibration patterns.** On the iPhone, open **Watch > Sounds and Vibration**. On the watch, open **Not Wearable > Settings > Notifications**. Choose **Call Vibration** and **Notification Vibration** independently from Classic, Short, Long, Triple and Heartbeat. The notification vibration switch applies to notifications. Not Wearable call channels keep vibrating.
- **Read notifications aloud.** Open **Watch > Notifications > Read Notifications Aloud** on the iPhone. Turn it on, choose the apps set to **Buzz**, then pick a language and speed. Install an offline voice for that language on the watch. **Headphones Only** is on by default and needs headphones routed directly to the watch. On Wear OS versions based on Android 12 rather than Android 13 or later, Not Wearable cannot verify that route, so it stays quiet with **Headphones Only** enabled. Do Not Disturb, calls and Hide Details also keep speech quiet.
- **No buzz while you use the iPhone:** turn on **Quiet While iPhone Is Unlocked** in the same places. Notifications still show on the watch, and calls still ring. It needs the iPhone app and a passcode on the iPhone. iOS doesn't tell apps whether the screen is on, only whether the iPhone is unlocked, and it can take some seconds after locking before the watch buzzes again. If the iPhone doesn't answer within a second, the watch buzzes.
- **How an alert looks:** on the watch (Settings > Notifications) or in the iPhone app, **Pop Up on Screen** decides whether a new notification lights the screen (off: it waits in the list; silent ones never pop up; calls always do), **Show Full Text** off gives a short version of the message, and **Hide Details** shows only the app's name and "New notification" until you tap it on the watch. Reply and Clear still work. Wear OS doesn't let an app wake the screen itself for one notification: Not Wearable sends the ones that shouldn't pop up through a separate channel ("Without Screen Wake") with lower importance.
- **Reply:** open a message from the Messages app and tap **Reply**. The watch needs the sender in the contacts it copied from the iPhone; open **Phone** in Not Wearable to bring them up to date.
- **Phone:** your recent calls and contacts. Tap one to call it through the iPhone, with the sound on the watch. Contacts are copied again at most once a day, or when you tap **Update from iPhone**. **Search** finds a contact by any part of the name or number, and a contact with several numbers asks which one. **Keypad** dials any number (hold 0 for +); it can't send tones once a call is going, and it won't dial emergency numbers.
- **New message:** **Phone > New Message**, pick a contact or type a number, then speak, type or tap a quick reply. Check who it's going to and tap **Send**. The iPhone sends it as an iMessage or text, and the watch says whether it went.
- **Share:** sends what you copied on the watch, a screenshot or a recording to the iPhone. From the iPhone, use **Watch > Share with Watch** in the Not Wearable app, or the **Send Text to Watch** and **Send File to Watch** actions in Shortcuts (with **Get Clipboard** before it, the first one sends the iPhone's clipboard). Photos arrive in the watch's Gallery, other files in its Downloads, and text on its clipboard.
- **Apps and watch faces:** on the iPhone, tap **File** under **Watch > Share with Watch** and pick a Wear OS app or watch face (an `.apk` file, up to 16 MB). The watch shows **Install?**; tap it, and allow Not Wearable to install apps the first time.
- **Voice:** tap **Remind Me** and say what and when, like "call Omar tomorrow at 5". It goes to Reminders on the iPhone (turn on **Calendar and Reminders** in the iPhone app first). **Record** makes a voice memo, which goes to Files on the iPhone.
- **Calendar:** on the **Up Next** screen, tap a reminder's ring to complete it in Reminders; you have a few seconds to undo, or longer while the iPhone is out of reach. A repeating reminder moves on to its next date. Under **Voice**, **New Event** adds to the iPhone's default calendar: say a title and pick day, time and length, or say it all, like "lunch with Sam tomorrow at 1 pm for an hour" (English). You see it before it's sent. Without the iPhone, ticks and events wait on the watch.
- **Favourites tile:** long-press the watch face, add tiles, and pick **Favourites**. It shows the people you call most, once **Phone** has brought your recent calls over.
- **Morning summary:** the first time you look at the watch after 4 AM, a card with the weather, your first event, your sleep and the iPhone's charge. Turn it off under **Settings > Alerts**.
- **Health alerts (opt-in):** turn on **Record health** first, then **Settings > Alerts**. **Heart Rate** notifies you when it stays above or below your limits over several readings while you seem to be resting (at most once an hour; not a medical device). **Time to Move** buzzes after about 50 minutes without enough steps, during the hours and weekdays you choose. Existing schedules keep all seven days. An overnight window follows the weekday on which it starts. On iPhone, **Watch > Health > Health Alerts** changes the settings saved on the watch. Set Samsung Health’s measurements in Samsung Health. **Workout Detected** asks "Start recording?" and opens Workout on the sport the watch noticed; tap Start there. Health data reaches the watch's recorder in batches, so alerts can come several minutes after the fact, and some are late by a quarter of an hour or more. None come in Do Not Disturb, asleep, off the wrist or while using an Android phone. An alert that this watch can't support is explained instead of offered; Workout Detected needs a watch that reports exercise on its own.
- **Shortcuts:** in Not Wearable on the iPhone, **Watch > Shortcuts**, type the names of the shortcuts you want, exactly as they are in the Shortcuts app. They show under **Shortcuts** on the watch. One runs straight away while Not Wearable is open on the iPhone; otherwise the iPhone shows a notification, and tapping it runs the shortcut. That's the most iOS allows an app.
- **Music:** in Not Wearable on the iPhone, **Watch > Music**, add songs or a folder from the Files app (up to 16 MB each; mp3, m4a, aac, flac, wav, ogg and opus). They land in the watch's **Music** folder, so its own music app finds them. Songs go one at a time, each confirmed by the watch, and carry on after a break in the connection; Bluetooth is slow, so a song takes a minute or more. Sending stops when the watch is low on storage, or at 15% battery and not charging. **Auto Sync** sends songs added to a chosen folder, when Not Wearable is open or the watch wakes it (iOS may pause it in the background; open Not Wearable to finish). Only songs sent from here can be removed from the watch with it. Apple Music and Spotify downloads are protected, and iOS doesn't let apps read them. The watch needs this version of Not Wearable too; an older one just doesn't answer, and nothing is sent.
- **Medication (opt-in):** in Not Wearable on the iPhone, **Watch > Health > Medication**, turn it on and add each medicine with its dose and times. The watch then reminds you at each time, also without the iPhone, with **Taken**, **Skip** and **Snooze 10 min**, and shows today's list under **Medication**; a reminder nobody answers for an hour shows as **Missed**. Reminders only say "Medication reminder" until you turn on **Names in Reminders**. Turning Medication off cancels the reminders and removes everything from the watch; **Delete History** on the iPhone asks first. Reminders use exact alarms, so they are on time even when the watch is asleep, and they come back after a restart, an update, or a change of time or time zone.
- **Cycle tracking (opt-in):** **Watch > Health > Cycle Tracking** on the iPhone. Log **Period Started**, **Period Ended**, flow and symptoms on the iPhone, or under **Cycle** on the watch (an entry made away from the iPhone is sent when it's back, once). After two past cycles you see an estimate of the next period; it is only an estimate, not for contraception or diagnosis. **Save Flow to Health** is separate and off until you turn it on: allow Menstrual Flow for Not Wearable in Health.
- **Quick replies:** in Not Wearable on the iPhone, **Watch > Quick Replies**, add, change, delete or reorder the replies the watch offers on a notification (up to 10), or reset them to the originals. A change made while the watch is away is sent when it next connects. Notifications already on the watch may still offer the old ones.
- **Mobile plan:** on the watch, **Settings > Mobile Plan** in Not Wearable; on the iPhone, **Watch > Mobile Plan**. It shows whether the watch has LTE and a plan, and **Open Mobile Plan** opens the watch's own screen (from the iPhone, tap the notification it puts on the watch). To add a plan, look under **Settings > Connections > Mobile networks > Mobile plans** on the watch (the names can differ). The sure way is Galaxy Wearable on an Android phone during the watch's first setup; Samsung's pages disagree on whether it works without one. Sharing your iPhone's number is up to your carrier. Not Wearable can't install a plan or scan a QR code, and never reads your number.
- **Sound.** In **Watch > Sounds and Vibration**, choose Sound, Vibrate or Mute, change the watch volumes, or pick a notification sound from the watch. The tone applies to Not Wearable notification channels. Mute needs **Do Not Disturb access** for Not Wearable, which the installers give.
- **iPhone left behind.** Choose Off, Vibration, Sound or Sound and Vibration under **Watch > Advanced** on iPhone or **Not Wearable > Settings > Alerts** on the watch. The alert triggers after two minutes out of reach. Earlier enabled settings become Sound and Vibration. Earlier disabled settings stay Off.
- **Now Playing.** Tap the playback indicator or Now Playing tile to open controls. The watch keeps playback controls available when iPhone playback starts. Android restricts automatically opening an activity from the background. [Android’s activity launch rules](https://developer.android.com/guide/components/activities/secure-bal).
- **Medical Info.** In **Watch > Medical Info** on the iPhone, turn on **Show on Watch**, enter the details you want to share and tap **Save Card**. On the watch, open **Health > Medical Info** or add and tap the **Medical Info** tile. Anyone holding your unlocked watch can read it. Turn off **Show on Watch** and tap **Remove Card** to delete it. The watch applies the removal on reconnect. Not Wearable keeps the fields outside backups and logs. Configure Emergency SOS and hard fall detection in Samsung **Safety and emergency** settings. [Samsung’s emergency settings guide](https://www.samsung.com/us/support/answer/ANS10002904/).
- **Camera:** tap **PHOTO** at the top to switch to **VIDEO**. Videos are saved to Photos on the iPhone, with sound if you allow the microphone.

## Battery

Contacts, replies and sharing only use Bluetooth while you use them. The watch and the iPhone talk about 8 times a second when there is nothing to send, instead of the usual 33, and more often only for the camera picture. The watch's processor sleeps between messages, and during a workout too: the sensors collect by themselves and hand over what they have when you look, at every kilometre, or when their memory is full. The iPhone app is only woken when the watch has something new, at most every two minutes for health data.

## If something goes wrong

- **The iPhone doesn't list Not Wearable:** check that the Android phone's Bluetooth is off and the watch says "Ready to Pair". Turn the iPhone's Bluetooth off and on. If it still isn't there, install the free **nRF Connect** app on the iPhone, scan, and connect to Not Wearable once from there.
- **Connected, but no notifications:** turn on Share System Notifications (step 3.3).
- **Pairing fails or loops:** forget Not Wearable on the iPhone and the iPhone on the watch, then pair again.
- **"Calls ring on the iPhone only" on the watch:** on the iPhone, open **Settings > Bluetooth** and tap **Galaxy Watch** (step 3.4).
- **Stops after a while:** check Sleeping apps again (step 2).
- **A crossed-out phone on the watch face:** that is the Android phone the watch was set up with, not the iPhone. In the watch's **Settings**, under **Advanced > Status indicators**, choose the option that slides them in and out: they then show for a moment only. This goes for the charging and Do Not Disturb icons too.
- **Anything else:** with the watch still connected to this PC, save a log (this is for Windows; on a Mac use `adb` with the same words) and read it before sharing it, because it can contain notification text:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" logcat -d -s MainActivity NotWearableService BleAdvertiser ConnStateMachine BleConnectionManager WatchCalls AndroidRuntime > log.txt
```

## Updating the watch app

On the watch: **Not Wearable > Settings > Updates**. It downloads the newest release over Wi-Fi and asks you to confirm. Or put the new `NotWearable.apk` in the folder and run the Windows or macOS installer again. The pairing is kept both ways.

An app you built yourself is signed with your own key, so a release can't be installed over it. Build again to update.
