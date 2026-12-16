#!/usr/bin/env bash
# Installs an existing Not Wearable APK over Wear OS wireless debugging on macOS.
set -eo pipefail

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
apk="$script_dir/NotWearable.apk"
package=com.notwearable.app
grant_settings=true

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --apk)
            [[ $# -ge 2 ]] || fail 'Pass the APK path after --apk.'
            apk="$2"
            shift 2
            ;;
        --skip-watch-settings-permissions)
            grant_settings=false
            shift
            ;;
        -h|--help)
            printf '%s\n' 'Usage: ./install-watch.sh [--apk PATH] [--skip-watch-settings-permissions]'
            exit 0
            ;;
        *) fail "Unknown option: $1" ;;
    esac
done

adb_path="$(command -v adb || true)"
if [[ -z "$adb_path" ]]; then
    adb_path="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
fi
[[ -x "$adb_path" ]] || fail 'adb was not found. Install Android platform-tools or Android Studio.'
[[ -f "$apk" ]] || fail "The app file is missing: $apk"

# adb can list the same watch twice, by address and by name.
find_watches() {
    local serial status hardware existing
    local seen=()
    watches=()
    while read -r serial status _; do
        [[ "$status" == device ]] || continue
        [[ "$("$adb_path" -s "$serial" shell getprop ro.build.characteristics </dev/null)" == *watch* ]] || continue
        hardware="$("$adb_path" -s "$serial" shell getprop ro.serialno </dev/null | tr -d '\r')"
        hardware="${hardware:-$serial}"
        for existing in "${seen[@]}"; do
            [[ "$hardware" != "$existing" ]] || continue 2
        done
        seen+=("$hardware")
        watches+=("$serial")
    done < <("$adb_path" devices | tr -d '\r')
}

read_address() {
    local address
    while read -r -p "$1 (IP:port) " address; do
        if [[ "$address" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}:[0-9]{1,5}$ ]]; then
            printf '%s\n' "$address"
            return
        fi
        printf '%s\n' 'That should look like 192.168.1.50:37123' >&2
    done
    return 1
}

find_watches
if [[ ${#watches[@]} -eq 0 ]]; then
    cat <<'INSTRUCTIONS'

On the watch (same Wi-Fi as this Mac):
  1. Settings > About watch > Software information > tap "Software version" until developer mode turns on
  2. Settings > Developer options > turn on ADB debugging, then Wireless debugging
  3. In Wireless debugging, tap "Pair new device"
INSTRUCTIONS
    pair_address="$(read_address 'Address on the "Pair new device" screen')"
    read -r -p 'Pairing code shown there (6 digits) ' code
    [[ "$code" =~ ^[0-9]{6}$ ]] || fail 'The pairing code must be six digits. Run this again.'
    "$adb_path" pair "$pair_address" "$code" ||
        fail 'Pairing failed. Open "Pair new device" again for a fresh code and retry.'
    printf '\n%s\n' 'Go back one screen on the watch. The main Wireless debugging screen has a different port.'
    connect_address="$(read_address 'Address on the Wireless debugging screen')"
    "$adb_path" connect "$connect_address" ||
        fail 'Connecting failed. Check Wireless debugging and try again.'
    find_watches
fi
[[ ${#watches[@]} -gt 0 ]] || fail 'No watch is connected. Check that both are on the same Wi-Fi and retry.'
[[ ${#watches[@]} -eq 1 ]] || fail 'More than one watch is connected. Run "adb disconnect" and retry with one.'

watch="${watches[0]}"
watch_adb() { "$adb_path" -s "$watch" "$@"; }

model="$(watch_adb shell getprop ro.product.model | tr -d '\r')"
sdk="$(watch_adb shell getprop ro.build.version.sdk | tr -d '\r')"
printf '\nFound watch %s (Android API %s)\n' "$model" "$sdk"
[[ "$sdk" =~ ^[0-9]+$ && "$sdk" -ge 31 ]] || fail 'Not Wearable needs Android API 31 or newer.'

watch_adb install -r "$apk" || fail 'Installing failed. Check the adb message above for details.'

printf '%s\n' 'Allowing Bluetooth, notifications, answering calls, health sensors, location for workouts and Do Not Disturb.'
for name in BLUETOOTH_CONNECT BLUETOOTH_SCAN BLUETOOTH_ADVERTISE POST_NOTIFICATIONS READ_PHONE_STATE ANSWER_PHONE_CALLS; do
    watch_adb shell pm grant "$package" "android.permission.$name" ||
        printf 'Could not grant %s. Accept it on the watch instead.\n' "$name" >&2
done
for name in ACTIVITY_RECOGNITION BODY_SENSORS BODY_SENSORS_BACKGROUND health.READ_HEART_RATE \
    health.READ_HEALTH_DATA_IN_BACKGROUND ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION; do
    watch_adb shell pm grant "$package" "android.permission.$name" 2>/dev/null || true
done
watch_adb shell cmd notification allow_dnd "$package" 2>/dev/null || true
watch_adb shell cmd appops set "$package" USE_FULL_SCREEN_INTENT allow || true
watch_adb shell cmd appops set "$package" REQUEST_INSTALL_PACKAGES allow || true
watch_adb shell cmd deviceidle whitelist "+$package" || true

if [[ "$grant_settings" == true ]]; then
    printf '%s\n' 'Allowing the optional watch settings controls in the iPhone app.'
    watch_adb shell cmd appops set "$package" WRITE_SETTINGS allow ||
        printf '%s\n' 'Could not grant WRITE_SETTINGS. Use the watch settings for those controls.' >&2
    watch_adb shell pm grant "$package" android.permission.WRITE_SECURE_SETTINGS ||
        printf '%s\n' 'Could not grant WRITE_SECURE_SETTINGS. Use the watch settings for those controls.' >&2
fi

watch_adb shell am start -n "$package/.MainActivity" >/dev/null
printf '\n%s\n' 'Installed. Not Wearable is open on the watch. Continue with step 3 in SETUP.md.'
printf '%s\n' 'When you are done, turn Wireless debugging off on the watch to save battery.'
