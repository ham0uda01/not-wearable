<p align="center"><img src="docs/icon.png" width="120" alt="Not Wearable logo"></p>
<h1 align="center">Not Wearable</h1>
<p align="center">Use a Samsung Galaxy Watch and Galaxy Buds with an iPhone.</p>

This is a personal project: free, open source and made in spare time. It has nothing to do with Samsung or Apple, and some features haven't been tested on every device.

## What it does

- **Watch:** iPhone notifications, calls, message replies, music, camera remote, weather, calendar, find my watch or iPhone, and watch settings from the iPhone.
- **Health:** steps, heart rate, sleep, workouts with maps, goals, water, food, mood and medication, saved to Apple Health if you allow it. An optional build with Samsung's Sensor SDK adds a stress estimate.
- **Buds:** battery, noise cancelling, ambient sound, equalizer, touch controls, widgets and Dynamic Island.

Samsung keeps ECG, blood pressure, blood oxygen and sleep stages to its own app.

## Supported devices

| Device | Support |
|---|---|
| iPhone | iOS 17 or newer |
| Galaxy Watch4 and newer | Wear OS 4 or newer. The project it comes from was used on a Watch7; this version's new features still need testing |
| Galaxy Buds4 Pro | Main model. Noise control works through a Galaxy Watch, which iPhone 17 and newer need for it |
| Galaxy Buds3 Pro | Reported to work by Pinna |
| Galaxy Buds2 Pro | Mixed reports |
| Galaxy Buds FE, Buds3 FE | Battery only, by reports |
| Other Galaxy Buds | Not tested |

## Install

You need a computer for the watch app, once. The watch must have been set up with any Android phone before.

1. **Watch:** turn off Bluetooth on that Android phone. Download this project, put `NotWearable.apk` from the [releases page](https://github.com/ham0uda01/not-wearable/releases/latest) in its folder and install [adb](https://developer.android.com/tools/releases/platform-tools). Then run `./install-watch.sh` on a Mac, or `powershell -ExecutionPolicy Bypass -File .\install-watch.ps1` on Windows. It tells you what to tap.
2. **Pair:** on the watch, open Not Wearable and tap **Start Pairing**. On the iPhone, open **Settings > Bluetooth**, tap **Not Wearable**, then turn on **Share System Notifications** under its ⓘ.
3. **iPhone:** download `NotWearable.ipa` from the [releases page](https://github.com/ham0uda01/not-wearable/releases/latest) and install it with [Impactor](https://github.com/claration/impactor/releases) and your Apple ID ([steps](SETUP.md#install-it-the-first-time)). Open it and allow Bluetooth. With a free Apple ID it has to be renewed every 7 days; [SideStore](SETUP.md#update-it-without-the-computer) can do that on the iPhone.
4. **Buds:** pair them in the iPhone's Bluetooth settings, then choose them in the **Buds** tab.

If you used Galaxios on the watch, uninstall it first, so that the two don't compete for the iPhone.

More detail and help: [SETUP.md](SETUP.md).

> Is the setup too hard, or do you want a more secure way to install the app? [Contact me](https://github.com/ham0uda01/not-wearable/issues/new).

## Build it yourself

- **iPhone:** `brew install xcodegen`, then `cd ios && xcodegen generate`, and open `NotWearable.xcodeproj` in Xcode.
- **Watch:** `./build-watch.sh` on a Mac with Android Studio. It makes `NotWearable.apk`.

## Privacy

No account, no ads, no tracking, no server. The watch, Buds and iPhone talk directly over Bluetooth. Only these go online: app icons and names (App Store), watch app updates (GitHub), and, if you turn them on, the weather (Open-Meteo) and maps (Apple).

In **Watch > Notifications > App Notifications > Add App**, only the text you type is sent to Apple's App Store search. Icons returned by Apple are loaded from its artwork service. The built-in Apple app list and the filter for apps already on your watch work locally. App choices travel between your watch and iPhone over Bluetooth.

## Credits

Not Wearable is built on the work of others:

- [Galaxios](https://github.com/sherifrahim/galaxios) by sherifrahim and its contributors: the project this one comes from (MIT).
- [WatchBridge](https://github.com/rajtiwariee/watchbridge) by Raj Tiwari, where Galaxios began (MIT), and the versions by [WasThatRudy](https://github.com/WasThatRudy/watchbridge), [Irwanripansyahh](https://github.com/Irwanripansyahh/watchbridge) and [Faizanabid1](https://github.com/Faizanabid1/OpenGalaxyWatch).
- [Pinna](https://github.com/ZASAonSK/Pinna): how Galaxy Buds talk to an iPhone ([MIT](docs/licenses/Pinna.txt)).
- [PairFree](https://github.com/Omega-Destroyer/PairFree), [GalaxyBudsClient](https://github.com/timschneeb/GalaxyBudsClient) and [BudsBar](https://github.com/PROVE1352/BudsBar): references for the Buds' Bluetooth messages.
- [Loxis](https://github.com/geclon/Loxis) by geclon: ideas for replies, contacts and sharing.
- [Inter](https://github.com/rsms/inter) ([SIL Open Font License](docs/licenses/Inter.txt)) and [Open-Meteo](https://open-meteo.com).

## Licence

[MIT](LICENSE). Samsung, Galaxy Watch and Galaxy Buds are trademarks of Samsung Electronics. Apple, iPhone and Apple Health are trademarks of Apple Inc. App icons belong to their owners and only show which app a notification comes from.
