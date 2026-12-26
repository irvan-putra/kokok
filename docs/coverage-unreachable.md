# What the gate's red number is made of

The coverage gate counts every line this repository writes, and it has no exclusion list and no
ignore rule. A line is either covered or it is unfinished work, and this file says what each
unfinished line needs. Nothing here excuses a line; the earlier version of this file did, and it
was wrong to.

## The seams that replaced the defensive catches

These were the lines that no test could reach. Each now sits behind a named seam, and a test drives
the failure through it:

- `FeedCrypto.readJsonKeyset` registers Tink's configs itself and declares `GeneralSecurityException`,
  so registration failure reaches the caller that drops the envelope. The static block's catch is
  gone rather than documented.
- `ReminderModel.toJson` declares `JSONException`. Every value it puts is a String, an int, a boolean
  or a JSONArray, so nothing there can throw; the catch existed only to satisfy the checked signature.
- `CountdownLayout.build` is the seam the notification body is built through. Two tests swap it: one
  for a body that throws while building, one for a body that refuses the text it is given.
- `AlarmRinger.buzz` is the vibrator call. A test replaces it with one that throws and asserts the
  alarm still rings on the sound path.
- `NightNoiseStore.atomicFor` and `SleepStore.atomicFor` are the atomic files those stores write
  through. A test swaps in one whose write throws, and asserts the rollback and that the store still
  reads afterwards.
- `NightNoiseService` writes its teardown through the same store seam. A test fails the final write
  and asserts the session still ends and the microphone is still released.
- `MainActivity.pickSound`, `copyText` and `shareText` are the ringtone picker, the clipboard and the
  share sheet. One test refuses all three and asserts the screen still works.

## Lines that need a device, not a seam

These are unfinished work, not exceptions. They need an instrumented test on a phone or an emulator,
which this repository does not have yet:

- `SnoreClassifier.kt`: the scoring path, the buffer handling and the model load all run a bundled
  TensorFlow Lite model through `org.tensorflow.lite.Interpreter`, which has no JVM implementation.
  Its caller treats a null classifier as "keep sound levels only", so none of it is load-bearing for
  the alarms.
- `SleepMonitoring.kt`: the Google Play services sleep path, past the availability and permission
  checks. A JVM test has no Play services, so it always takes the early return.
- `NightNoiseService.kt`, `AlarmRingService.kt`, `AlarmBootAudio.kt` and the receivers: the paths a
  phone drives and a JVM does not, the microphone and the foreground service among them.
- `MainActivity.kt`: the permission dialogs and the sleep enable flow, which need an activity under
  an emulator rather than a rendered view.
