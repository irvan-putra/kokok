# kokok

Alarms set for you by your assistant that ring fully offline once applied. AGPL-3.0.

Install: signed APKs on the
[releases page](https://github.com/irvan-putra/kokok/releases), also listed
in the [kaji gallery](https://vanipy.com/kaji/apk/).

The roadmap is the [Roadmap](#roadmap): one line per item, each pointing at its issue.

## How it works

1. Your assistant publishes an encrypted, signed feed document to a hosted file URL.
2. The app fetches it over HTTPS (redirects are not followed), verifies the signature,
   decrypts it with a key that never leaves the phone, and applies the result with
   `AlarmManager.setAlarmClock` — exact, survives Doze, and shows over the lockscreen.
   The fetch is conditional: it sends back the ETag (or date) the host gave for the
   feed it last applied, and a 304 means "nothing changed", so no bytes are
   downloaded and nothing is re-applied (his review choice 2026-12-11). A host that
   sends no validator simply never answers 304.
3. Once applied, every alarm rings with no network at all.

**Publishing a feed is not proof an alarm is set.** The phone must fetch and apply it.
The app shows the last sync time and exactly what it applied. There is no automatic
phone-to-assistant acknowledgement in v1: confirmation is the on-screen alarm list,
plus an optional message you choose to send yourself.

## Feed format

- Envelope JSON: `{"v":1,"kid":...,"enc":"<base64>","sig":"<base64>"}`; the signature
  covers the UTF-8 bytes of the `enc` string.
- Crypto: Google Tink on both ends, identical key templates —
  hybrid `ECIES_P256_COMPRESSED_HKDF_HMAC_SHA256_AES128_GCM`, signature `ECDSA_P256`,
  HKDF context `kokok-feed-v1`. No homegrown primitives.
- Document: `{"v":1,"rev":N,"updated":...,"tz":...,"alarms":[{"id","label","atMillis","snooze"}],
  "reminders":[{"id","label","time","days","snooze","ring"}]}`.
  `atMillis` is an absolute instant; the phone renders it in its current timezone.
- Reminders are optional and recurring: `time` is a phone-local wall-clock `"HH:mm"`,
  `days` an optional ISO weekday list (1=Mon..7=Sun; omitted or empty means every day),
  `snooze` the "again" interval in minutes (default 60), and `ring` selects the full
  ringer (true) or a heads-up notification (false, default). Older app versions
  ignore the field.
- `kind` says what the reminder scores, and it is the only field that changes what the
  notification means. Omitted means `timed`, which is every reminder that existed before
  the field, so an old feed keeps working unchanged; an unknown kind is refused rather
  than read as timed.
  - `timed`: fires at `time`. The score is the occurrence; "done" ends it for the day.
  - `checkin`: once a day, no appointment. `time` is when it arrives (default `08:00`)
    and is never shown as a time. The score is the streak, counted from the done dates;
    its deadline is the end of the day and the notification counts that down.
  - `quota`: collect `target` stamps between `window_start` and `window_end`
    (`"yyyy-MM-dd"`, both required, start not after end). Gaps cost nothing; the score is
    how many are inside the window, and the deadline is the day the window closes.
  One app can be more than one of these at once: Webnovel is a `timed` reminder for its
  vouchers and a `checkin` for its own check-in, two entries in the same feed.
- Writer: `tools/feed_write.py` (Python Tink), cross-verified against the Android
  reader in both directions by unit tests.

## Using it with your own Instinct

Fork this repository and let your own Instinct publish to your fork: it writes your alarms
and reminders into `feed/feed.json` with `tools/feed_write.py`, encrypted to your phone's
pairing key and signed with a publisher key of its own, and your phone pairs with your
fork's feed address. Nothing in this repository is specific to one person's feed; the file
it publishes is the whole of the configuration.

The writer carries all three kinds of reminder (see Feed format above), which is what
makes this worth doing for a friend: their check-in, their slot-based check-in and their
quota arrive as themselves rather than as a timed reminder. `tools/test_feed_write.py`
proves it by putting one of each through encrypt and decrypt and comparing the document
unchanged.

## Fail-closed semantics

- `rev` must be strictly increasing: replayed or rolled-back feeds are rejected whole.
- Any signature or decrypt failure drops the whole envelope.
- An alarm absent from the feed is canceled. On-device test alarms are never
  feed-managed.
- A fired or dismissed alarm never rings again, even if the feed still lists
  it. Repeating alarms use a fresh id per occurrence (id + date).
- A ringing alarm keeps ringing until you dismiss or snooze it; there is no
  auto-silence timeout.
- An alarm found late rings immediately, no matter how late. AOSP DeskClock instead
  posts a "missed alarm" notification without ringing; kokok deliberately rings.
- Reboot before first unlock: stored state lives in device-protected storage and the
  boot receiver handles both `LOCKED_BOOT_COMPLETED` and `BOOT_COMPLETED`, so
  rescheduling works even on a still-locked phone. Time/timezone changes re-evaluate
  against the fresh clock.
- A reminder occurrence is id + local date, the same rule repeating alarms use.
  "done" ends today's occurrence for good; "again" (or swiping the notification
  away) re-fires it after the reminder's snooze minutes. A reminder absent from
  the feed stops future occurrences; done history is kept.
- A reminder found late fires immediately, but only within its own day; a past
  day's occurrence never fires. Reminders resume after the first unlock following
  a reboot — they are notification-level and not mirrored into device-protected
  storage.

## Alarm history (0.5.2)

Past alarms stay in the list on purpose: a dismissed, canceled or missed record is how the app
knows that alarm already ran, so a feed that still lists it cannot ring it again.

- **Clear alarm history** (in the alarms section, only shown when there is history) deletes those
  records. Scheduled alarms, a ringing alarm, reminders and the pairing are untouched.
- **They are gone, not archived.** No copy stays on the phone: no stored label, time or record,
  and nothing to restore.
- **A cleared alarm never rings again.** Clearing keeps one thing per cleared id, the id itself, in
  a small capped list (500 ids, no labels and no times) that the sync treats as already finished.
  Without it a later feed that still listed an old alarm would make it ring immediately. That list
  is not shown anywhere in the app.

## Permissions, and why

| permission | why |
|---|---|
| `USE_EXACT_ALARM` / `SCHEDULE_EXACT_ALARM` | exact alarm timing |
| `RECEIVE_BOOT_COMPLETED` | reschedule after reboot |
| `POST_NOTIFICATIONS` | the ringing full-screen notification |
| `USE_FULL_SCREEN_INTENT` | show the ringing screen over the lockscreen |
| `WAKE_LOCK` / `VIBRATE` | wake and alert while ringing |
| `INTERNET` | feed sync + update check |
| `REQUEST_INSTALL_PACKAGES` | optional in-app update via the system installer |
| `RECORD_AUDIO` / `FOREGROUND_SERVICE_MICROPHONE` | only the optional, off-by-default night noise levels below; never used unless you tap start |

The setup checklist on the main screen reads the actual runtime values on your phone
(Android release, exact-alarm grant, full-screen intent, notifications, battery
optimization) and only shows what needs attention. Battery-optimization exclusion is
optional and off by default.

## Building and releasing

- `gradle assembleDebug` / `gradle testDebugUnitTest` (JDK 17, Android SDK 34).
- CI (`.github/workflows/build.yml`): unit tests, rendered UI screenshots, an API-34
  emulator job that installs the APK, sets a test alarm, and captures the real
  ringing screen; and a manual signed-release job (`workflow_dispatch` with a version)
  that signs with the permanent repo-secrets key and publishes a direct
  `kokok-vX.Y.Z.apk` prerelease asset. The trusted checksum is GitHub's
  per-asset digest; earlier releases also carry SHA-256 sidecar files,
  kept but no longer published for new releases.

## Honest limits

- Sync is periodic (JobScheduler, ~30 min, OS may delay) plus manual "sync now". An
  unchanged feed answers 304 and costs no download; the status line says so.
  An alarm published seconds before its time may arrive late; the late-grace rule
  above decides what happens then.
- The feed URL is a secret-ish bearer URL but not baked into this repo; it is entered
  at pairing time.
- v1 has no automatic acknowledgement channel from the phone to the assistant.

## Pairing configuration (recovery branch, not a released feature)

The app can review pasted pairing JSON or text shared to kokok. Only the HTTPS
feed URL and publisher **public** verification keyset belong in this configuration.
The writer's `pair --url ... --verify publisher-public.json --out pairing.json`
command prepares that non-secret configuration. No operational endpoint or signing
key is provided by this code. Never use synthetic test keys for a real feed.

Import shows a trust review before changing anything. Replacement retains the
phone key, alarm records and monotonic revision floor. The next feed must exceed
the existing revision, even from a replacement publisher. Its full alarm list can
cancel omitted remote alarms and ring overdue alarms immediately. Local test
alarms are excluded from remote cancellation. Canceling the review changes nothing.
A successful configuration import is not an alarm receipt; inspect the applied
revision and on-device alarm list after sync. Publisher rotation needs explicit
review of the new public keyset and a higher revision, not a replay-state reset.

Known custody limit: the phone keyset is in app-private device-protected storage,
not hardware-backed Keystore storage. Backup is disabled. The example writer's
private-key JSON paths are an interface, not a safe production custody solution.
Protected publisher custody and endpoint approval remain separate operational
choices. Never publish keys, plaintext alarms, or personal pairing configuration.


## Optional estimated sleep (0.2.0 experiment)

Sleep monitoring is off by default. Enable it on the phone and grant Android's Physical activity permission. Initial support is SDK 29+ with available Google Play services; older Android 26-28 alarm support is unchanged. Actual provider registration and later valid events, not just installed services, determine availability. If registration fails or data is missing, Kokok says so rather than inventing sleep. The sleep provider itself adds no microphone, camera, fine-location or background-location permission (the separate night noise option below adds a microphone permission). Sleep estimates never change alarm times.

The provider estimates sleep from phone signals. It cannot prove sleep, REM, stages, attention or medical health. A still phone in darkness is not proof its owner sleeps. Daily segments may arrive only after high-confidence awakening; classification intervals are not guaranteed. Power-saving, missing sensors and unavailable Play services can leave gaps. Existing alarms and dismissal work independently.

Kokok keeps at most 30 estimated windows and the last confidence observation in a separate credential-protected private store, unavailable before unlock. It does not add telemetry or upload sleep records. Copy private summary is explicit and puts the summary on the clipboard, where the user decides whether to share. Stop unregisters; if provider removal fails this is visible and local callbacks are still ignored. Clear records removes Kokok sleep data, not alarms or provider history. Backup is disabled in the app manifest. Provider on-device inference does not establish a blanket no-collection claim for Google Play services.

Sleep subscription restoration runs only after unlock/normal boot or app replacement if the user previously enabled it, separate from direct-boot alarm recovery. Previously detected segments returned at registration are deduplicated, not presented as newly measured nights.

Dependency source conflict: the Sleep guide currently names 25.0.0/minSdk29. Google's Maven repository provides 21.4.0 with library/transitive minSdk23 and Sleep API classes, while 25.0.0 is absent. The 21.4.0 artifact uses Kotlin 2.3 metadata, incompatible with the existing Kotlin 2.0.20 compiler; this experiment pins 21.3.0 rather than silently upgrading the compiler. This project keeps application minSdk26 and gates only the optional sleep feature at 29+, without a manifest minSdk override. Build and runtime tests must still qualify this experiment. The API reference documents legacy permissions on older APIs, but enabling sleep below 29 is not part of this initial version.

Sources:
- https://developers.google.com/location-context/sleep
- https://developers.google.com/android/reference/com/google/android/gms/location/ActivityRecognitionClient
- https://developers.google.com/android/reference/com/google/android/gms/location/SleepSegmentEvent
- https://developers.google.com/android/reference/com/google/android/gms/common/GoogleApiAvailability
- https://dl.google.com/dl/android/maven2/com/google/android/gms/play-services-location/maven-metadata.xml
- https://developers.google.com/android/guides/play-data-disclosure (covers only the named core SDKs, not a full Sleep SDK privacy guarantee)

Tests use synthetic timestamps and labels only. Host/render or emulator results are not real overnight sleep accuracy or physical-device support evidence.

## Optional night noise levels (0.4.0)

Off by default and separate from sleep estimates. Nothing listens until you tap **start night listening**, accept the explanation, and grant Android's Microphone permission.

- **Levels, not recordings.** The microphone is read in half-second buffers held in memory only, turned into one loudness number, and the buffer is zeroed. Audio is never written to disk, never sent anywhere and never handed to another app. No `MediaRecorder`, no files, no network call.
- **What is kept.** One average and one peak per minute (dBFS, relative to this phone's microphone, not calibrated room noise), for at most 14 nights, in a credential-protected private file apart from the alarm, feed and sleep stores. Backup is disabled. Nothing is uploaded; Copy private summary puts the summary on the clipboard only when you tap it. Clear removes the levels.
- **Only during a session.** It runs as a foreground service with a visible notification and Android's microphone indicator. It stops when you tap stop (in the app or the notification), when any alarm fires, after 10 hours, or when Android ends it. It is not restarted after a reboot or crash.
- **Never changes alarms.** It does not call the alarm scheduler or read the feed. Alarm rings and backups stay independent of it. An alarm closes the microphone after the ring has started.
- **What it cannot do.** It does not detect words, sleep or sleep stages. Snoring is detected only if you tick the experimental box described below. Loud minutes are only minutes at least 10 dB above that night's median minute. Another app holding the microphone can make minutes look silent. It costs some battery.

### Experimental snoring estimate (0.5.0)

A separate box in the start dialog, unticked every time. If ticked, a small general sound model bundled in the app, [YAMNet](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet) (class "Snoring", about 4 MB, file and checksum in `app/src/main/assets/YAMNET-NOTICE.txt`), runs on the phone on the same in-memory buffers (a sliding 0.975 s window about every half second). Per minute, only the share of windows scored at or above 0.3 and the peak score are stored; a minute is "snoring-like" when at least a quarter of its windows are. No audio is saved or sent, and there is no network call. It adds the TensorFlow Lite runtime (extra app size) and no new Android permission.

- **Never trained on your voice.** It can miss real snoring and can call other sounds snoring (breathing, drinking and can opening scored high in a local check). That check used 40 public ESC-50 snoring clips against 245 other clips: at the 0.3 window threshold 39 of 40 snoring clips and 4 of 245 other clips scored at or above it. Those are clean 5 s clips, not a phone on a nightstand and not your snoring, so it is a sanity check, not an accuracy figure.
- **Failure is visible.** If the model cannot load or fails mid-night, listening continues with levels only and the status says so.
- The license of the YAMNet source repository is Apache-2.0; the converted TFLite file's own license was not independently verified.

Tests cover the windowing, aggregation and storage logic with synthetic data and check the bundled model file's checksum. The model itself running on a phone, and a real night, have not been tested.

## Roadmap

Ideas, not built yet.

- **Night-listening pill (idea).** Night listening already runs as a foreground service with a visible notification. On Android 16, promote that notification to a Live Update: a status-bar chip showing that listening is on, with a Stop action, so the session is visible and stoppable without opening the app. Everything else stays as it is: microphone indicator, in-memory buffers only, no recordings. It exists only during a real listening session; below Android 16 the notification is unchanged. Background: [Continue Reading pill](https://vanipy.com/kaji/continue-reading-pill/). Nothing built. Tracked as issue #2.
- **Redo the sleep experiment (idea).** Rethink on-device sleep monitoring from the phone's own signals, including the wake-timing idea (an alarm that aims for a good moment inside an agreed wake window) that was discussed but never agreed or built. Open questions carried over from that discussion: whether input stays phone-only or includes a wearable, and what wake window to use. The shipped optional experiments stay as they are: estimated sleep (0.2.0), night noise levels (0.4.0) and the snoring estimate (0.5.0). Existing alarms are untouched. Nothing built. Tracked as issue #3.
- [Mutation testing: PIT on the JVM unit tests, the gate and the first measurement](https://github.com/irvan-putra/kokok/issues/6)

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.
- [#2 Night-listening pill](https://github.com/irvan-putra/kokok/issues/2)
- [#3 Redo the sleep experiment](https://github.com/irvan-putra/kokok/issues/3)
- [#6 Mutation testing: PIT on the JVM unit tests, the gate and the first measurement](https://github.com/irvan-putra/kokok/issues/6)
- [#11 the code-rollback fixture fetches a commit no branch holds](https://github.com/irvan-putra/kokok/issues/11)
