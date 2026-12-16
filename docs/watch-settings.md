# Watch settings Not Wearable could read and change

Read over adb on 16 December 2026 from a Galaxy Watch8 Classic (SM-L505F), Android 17 (API 37), One UI Watch 9.0, software L505FXXU3BZJ7. Afterwards the first values were written back over adb, and all of them read back as written. Another model or software version may use other keys or values: check that a key exists and holds a known value before showing a switch for it.

**Evidence**

- **Confirmed:** the key changed, live, in the order the switch was flipped by hand.
- **Matched:** the key changed while the recorder was offline, among a known list of switches. It was paired with its switch by name, not seen alone.
- **Read:** the key exists, and its name fits. It was not seen to change.

**What an app may write**

From Android 16's source ([SettingsProvider](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r1/packages/SettingsProvider/src/com/android/providers/settings/SettingsProvider.java), [Settings](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r1/core/java/android/provider/Settings.java)); this watch runs Android 17, with Samsung's changes:

- **Global and secure:** allowed with `WRITE_SECURE_SETTINGS`, granted with adb.
- **System, public keys:** allowed with `WRITE_SETTINGS`.
- **System, any other key:** refused with an exception for an ordinary app that targets API 23 or newer, whatever permissions it has. Not Wearable can read these at most.

So "allowed" below means by Android's rules. **No write from Not Wearable has been tried on a watch**: adb may write keys an app can't. A changed value doesn't prove that the watch acts on it. After a write, read the value back, and check the effect on a real watch.

## Display

| Setting | Table | Key | Values seen | Evidence | App may write |
|---|---|---|---|---|---|
| Brightness | system | `screen_brightness` | 8 (top of the scale not checked) | Read | Yes, public |
| Adaptive brightness | system | `screen_brightness_mode` | 1 on | Read | Yes, public |
| Always On Display | global | `ambient_enabled` | 1 on, 0 off | Confirmed | Allowed |
| Raise wrist to wake | global | `ambient_tilt_to_wake` | 1 on, 0 off | Confirmed | Allowed |
| Touch screen to wake | global | `ambient_touch_to_wake` | 1 on, 0 off | Confirmed | Allowed |
| Turn bezel to wake | global | `setting_wake_by_turning_bezel` | 1 on, 0 off | Confirmed | Allowed |
| Screen timeout | system | `screen_off_timeout` | 15000 (milliseconds) | Read | Yes, public |
| Show last app | global | `setting_show_last_app_within_time` | 5 (within 5 seconds), 0 | Confirmed | Allowed |
| Font size | system | `font_scale` | 1.0 | Read | Yes, public |
| Touch sensitivity | system | `setting_touch_sensitivity_on` | 1 on, 0 off | Confirmed | No |
| Show charging info | system | `charging_show_info` | 1 on, 0 off | Confirmed | No |

`device_font_scale` (system, 1.0) also exists; which one Samsung's Font size changes is not known. Raise wrist and touch to wake changed within the same two-second reading; their names tell them apart.

## Battery

| Setting | Table | Key | Values seen | Evidence | App may write |
|---|---|---|---|---|---|
| Battery protection | global | `protect_battery` | 1 on; the key is absent until first used | Confirmed | Allowed |
| Auto power on | global | `auto_boot_setting` | 1 on, 0 off | Confirmed | Allowed |
| Power saving | global | `low_power` | 0 off | Read | Allowed, but doubtful |

Power saving also left `psm_*`, `low_power_*` and `restricted_device_performance` keys behind, so writing `low_power` alone may not do what Samsung's switch does. Treat it as unproven and open the watch's page instead. Never write the `psm_*` keys.

## Sounds and vibration

| Setting | Table | Key | Values seen | Evidence | App may write |
|---|---|---|---|---|---|
| Vibration strength | global | `setting_vibration_intensity` | 3, 1 | Matched | Allowed |
| Long vibration | global | `setting_long_vibration_on` | 0 short, 1 long | Matched | Allowed |
| Call vibration | global | `setting_ringtone_vibration_pattern` | 11 (Basic call), 17 (name not noted) | Matched | Allowed |
| Notification vibration | global | `setting_notification_vibration_pattern` | 75 (Basic), 88 (name not noted) | Matched | Allowed |
| Ringtone | system | `ringtone` | a media address | Read | Yes, public |
| Notification sound | system | `notification_sound` | a media address | Read | Yes, public |
| Touch sounds | system | `sound_effects_enabled` | 1 on, 0 off | Matched | Yes, public |
| Keypad tones | system | `dtmf_tone` | 1 on, 0 off | Matched | Yes, public |
| Touch vibration | system | `haptic_feedback_enabled` | 1 on, 0 off | Matched | Yes, public |
| Screen lock sound | system | `lockscreen_sounds_enabled` | 1 on, 0 off | Matched | No |
| Keypad vibration | system | `dialing_keypad_vibrate` | 1 on, 0 off | Matched | No |
| Keyboard sound | system | `sip_key_feedback_sound` | 1 on, 0 off | Matched | No |
| Keyboard vibration | system | `sip_key_feedback_vibration` | 1 on, 0 off | Matched | No |
| Charging sound | secure | `charging_sounds_enabled` | 1 on, 0 off | Matched | Allowed, but an app may not be able to read it |
| Charging vibration | secure | `charging_vibration_enabled` | 1 on, 0 off | Matched | Allowed, but an app may not be able to read it |
| Hourly chime | global | `setting_watchface_hourly_chime_on` | 1 on, 0 off | Matched | Allowed |

"Short and strong" was strength 3 with long vibration 0. Vibration pattern numbers belong to Samsung's own list: offer only the ones in this table. Use Android's sound picker and `RingtoneManager` for the two sounds. Sound mode and volume stay with `WatchSound.kt`, never with `mode_ringer`.

## Buttons and gestures

| Setting | Table | Key | Values seen | Evidence | App may write |
|---|---|---|---|---|---|
| Quick button: action | global | `setting_action_button_press` | `package/service or activity` | Matched | Allowed |
| Quick button: start with | global | `setting_action_button_start_method` | 0 short press, 1 (name not noted) | Matched | Allowed |
| Home button: double press | global | `setting_home_key_double_press` | `package/activity` | Matched | Allowed |
| Home button: long press | global | `setting_home_key_long_press` | `googlevoiceassistant/googlevoiceassistant`, `com.samsung.android.bixby.agent/com.samsung.android.bixby.WinkService` | Matched | Allowed |
| Back button: short press | global | `setting_recent_key_short_press` | 1 previous screen, 0 (name not noted) | Matched | Allowed |
| Double pinch/shake | global | `setting_gesture_quick_action_on`, `setting_gesture_dismiss_on` | 1 on, 0 off | Matched, which key does which is not known | Allowed |
| Knock knock | global | `setting_gesture_launch_on` | 1 on, 0 off | Matched | Allowed |

For the button actions, offer only apps that are installed, checked on the watch first. Whether the buttons accept a Not Wearable activity is not tested.

## General and advanced

| Setting | Table | Key | Values seen | Evidence | App may write |
|---|---|---|---|---|---|
| Orientation: wrist | global | `setting_watch_device_wrist_position` | 0 left, 1 right | Matched | Allowed |
| Orientation: buttons | global | `setting_watch_device_button_position` | 1 right, 0 left | Matched | Allowed |
| Auto launch media controls | system | `auto_launch_media_controls` | 1 on, 0 off | Matched | No |
| Show on Now bar | system | `media_controls_show_ongoing_icon` | 1 on, 0 off | Matched | No |

`user_rotation` (system) changed from 0 to 2 with the orientation, and went back to 0 by itself when the two keys above were written over adb, so the watch does act on them. Write both together, and never `user_rotation`.

## Never write

Screen lock, accounts, network, developer options, emergency SOS (`sos_*`) and fall detection (`b2b_auto_fall_*` and similar).
