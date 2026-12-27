# What ونيس can actually do on a phone

Written before anything was built, so "can it do X?" is a fact with a source, not an intention. Each
line names the API and what it costs in permissions. Four costs:

- **none** - nothing to ask: the app calls an API or opens another app's screen.
- **normal** - granted at install, never shown (e.g. `MODIFY_AUDIO_SETTINGS`).
- **dangerous** - a system prompt; refusing it disables the feature.
- **special access** - a Settings screen the user visits once.

## 1. Nothing but an intent (no permission at all)

These open another app's screen with the work filled in. The user's tap finishes it; the app cannot
do it silently - the platform's rule, not ours.

| What he says | API | Cost |
| --- | --- | --- |
| ابعت رسالة لفلان | `Intent.ACTION_SENDTO` with `smsto:<number>` | none - messaging app opens with the text ready |
| اتصل بفلان | `Intent.ACTION_DIAL` with `tel:<number>` | none - dialer opens with the number ready. A direct call is `ACTION_CALL` + `CALL_PHONE`, **dangerous** |
| صوّر | `MediaStore.ACTION_IMAGE_CAPTURE` | none **if the app does not declare `CAMERA`** - declaring it makes this throw `SecurityException` when not granted |
| شغّل المنبّه الساعة كذا / اعمل مؤقت | `AlarmClock.ACTION_SET_ALARM`, `ACTION_SET_TIMER` | none for us; the clock app declares `com.android.alarm.permission.SET_ALARM` |
| افتح كذا (another app) | explicit `Intent` via `setClassName` / `getLaunchIntentForPackage` | none, but the package must be **visible**: Android 11+ needs a `<queries>` entry or the call returns null |
| شارك ده | `Intent.ACTION_SEND` | none - share sheet |
| علي الصوت / وطّي | `AudioManager.setStreamVolume` | normal (`MODIFY_AUDIO_SETTINGS`) |
| افتح الواي فاي | `Settings.Panel.ACTION_WIFI` | none - opens the panel; the switch is his to tap |
| ظبط النور (brightness) | `Settings.System.putInt` + `Settings.System.canWrite` | **special access** via `ACTION_MANAGE_WRITE_SETTINGS` |
| اسكت الإشعارات (DND) | `NotificationManager.setInterruptionFilter` | **special access** - `ACCESS_NOTIFICATION_POLICY` |

Sources: [AlarmClock](https://developer.android.com/reference/android/provider/AlarmClock),
[Settings.Panel](https://developer.android.com/reference/android/provider/Settings.Panel),
[MediaStore.ACTION_IMAGE_CAPTURE](https://developer.android.com/reference/android/provider/MediaStore#ACTION_IMAGE_CAPTURE),
[Settings.ACTION_MANAGE_WRITE_SETTINGS](https://developer.android.com/reference/android/provider/Settings#ACTION_MANAGE_WRITE_SETTINGS),
[package visibility](https://developer.android.com/training/package-visibility).

## 2. Needs a dangerous permission (a prompt he has to accept)

| What | API | Permission |
| --- | --- | --- |
| Call directly, without the dialer | `Intent.ACTION_CALL` | `CALL_PHONE` |
| Send without opening the messaging app | `SmsManager.sendTextMessage` | `SEND_SMS` - and Play restricts it to apps whose core function is messaging |
| Torch | `CameraManager.setTorchMode` | `CAMERA` (the reference requires it) |
| In-app camera preview | `CameraDevice` | `CAMERA` |
| Hearing him | `SpeechRecognizer` / `AudioRecord` | `RECORD_AUDIO` - already held |

Sources: [CameraManager](https://developer.android.com/reference/android/hardware/camera2/CameraManager),
[NotificationManager](https://developer.android.com/reference/android/app/NotificationManager).

## 3. Not possible for an ordinary app. Do not promise these.

- **Wi-Fi on or off.** `WifiManager.setWifiEnabled` is dead for anything targeting Android 10+:
  "Starting with Build.VERSION_CODES#Q, applications are not allowed to enable/disable Wi-Fi ... this
  API will always fail and return false."
- **Bluetooth on or off.** `BluetoothAdapter.enable()` is dead from Android 13 for apps targeting 13+;
  the only route is `ACTION_REQUEST_ENABLE`, a dialog the user answers.
- **Airplane mode, mobile data, the GPS switch.** System apps only.
- **Play/pause another app's music.** `dispatchMediaKeyEvent` needs `MEDIA_CONTENT_CONTROL`, which
  only system apps hold; a media controller needs notification-listener access.
- **Silently operating another app** (tapping its buttons, reading its screen). That is accessibility
  service territory, and it is **not decided**: nothing is built until he answers.

## 4. Doing something at a time, not just reminding

The machinery in the app is enough to *fire* on time; it is not enough to *act* on time.

What exists: `ReminderStore` (SQLite: id, text, resolved, due_at, status), `ReminderScheduler`
(`AlarmManager.setExactAndAllowWhileIdle`, `canScheduleExactAlarms()` checked before every schedule,
re-armed on boot and on permission change), `ReminderReceiver` (posts a notification).

What a queued *action* needs:

1. **A payload in the row.** The table carries text only. An action needs a kind and its arguments
   (`sms` + number + body): one new column, or a second table keyed by reminder id.
2. **A receiver that can run the action, not only notify.** Same `PendingIntent`, another branch.
3. **The wall that decides the design:** since Android 10 a background app cannot start an activity.
   At fire time the app may (a) post a notification whose tap opens the prefilled screen, (b) do work
   that needs no UI, or (c) - only for alarm/call-type cases, with a permission - use a full-screen
   intent. It cannot silently open WhatsApp and press send.

So "ابعت رسالة الساعة ٣" has two honest shapes:

- **A notification at 3:00** that opens the message app with the text ready. One tap, works
  everywhere, no new permission. This is the one to build first.
- **A silent send at 3:00** with `SEND_SMS`: a dangerous permission, and Play restricts it. His call,
  and it covers SMS only - not WhatsApp.

Source: [background activity launch restrictions](https://developer.android.com/guide/components/activities/background-starts).

## 5. Network, and what stays on the device

Network is approved. The rule that shapes the code: **nothing that works offline may depend on it.**

- Always on device: alarms and reminders (`AlarmManager`, SQLite), the face, the local recogniser,
  the local voice, the rules brain with the persona and his projects. With the radio off, "صحيني
  الساعة ٧" still rings and it still answers in Arabic.
- The network is an addition - a better answer, a model, a lookup. Every call gets a short deadline,
  and a failure becomes one short Arabic sentence plus the local answer: never a spinner, never a
  blank screen, never a crash.
- Nothing on the UI thread waits on a socket. The face keeps breathing while a call runs.
- Permissions this adds: `INTERNET` and `ACCESS_NETWORK_STATE`, nothing else.

## 6. Hardware later

A board over USB-C that the app reads, writes and commands. Not built now. One design constraint: the
capability layer keeps a transport seam - a single interface with no implementation today, so a USB
serial transport drops in later without rewriting the layer above it.
