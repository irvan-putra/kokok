# The lines a JVM test cannot reach

The coverage gate counts every line this repository writes and stays red until every one is
covered. Some of them cannot be covered by a JVM test at all, and this file says which, and why,
so the red number has a stated cause instead of a quiet excuse. Everything not listed here is
reachable from a JVM and is unfinished work.

Measured at commit f0ba5f2, run 51965560623: 12219/13407 instructions, 919/1151 branches,
331/361 functions, 1857/1970 lines.

## Needs the device runtime

- `SnoreClassifier.kt` 15-17, 20-23, 27-30, 34-40. The class runs a bundled TensorFlow Lite model
  through `org.tensorflow.lite.Interpreter`. There is no JVM implementation of the interpreter and
  no second implementation to stand in for it, so the scoring path, the buffer handling and the
  model-loading path all need a device. The caller already treats a null classifier as "keep sound
  levels only", which is why nothing here is load-bearing for the alarms.

## Defensive catches that cannot be provoked without injection

Each of these guards a failure that would be a broken library or a broken platform, not a broken
input. None of them is deleted to reach a number: the preference is to make the failure injectable
so a test can provoke it, and until that is done they are counted as blocked, not excused.

- `FeedCrypto.java` 26-27. The static initialiser's catch around Tink's `HybridConfig` and
  `SignatureConfig` registration. Registration fails only if the library itself is unusable.
- `ReminderModel.java` 216-217. The catch around `JSONObject.put` calls that cannot fail for a key
  the same method just wrote.
- `CountdownLayout.kt` 41-42 and 55. The two catches that turn a `RemoteViews` that could not be
  built or written into a null, which the notification path already handles by not showing it.

## Needs Google Play services

- `SleepMonitoring.kt` 40-54 and 56. Everything past the `unavailable()` and permission checks in
  `register()`. A JVM test has no Google Play services, so `unavailable()` returns a message and
  the function always takes the early return; reaching the rest means faking
  `GoogleApiAvailability`, which nothing in this repository does. The same reason leaves the
  subscription callbacks in `unregister()` and the restore receiver's provider path uncovered
  (66-68, 78, 80-81, 91-97).

## A line the gate counts that is not a line

- `SleepMonitoring.kt` 33. That is `fun register(c: Context, done: () -> Unit = {})`, the
  declaration of the function. Kotlin emits no instructions for it, so no execution can ever mark
  it covered, and the gate counts it because it has no covered instruction. This is a property of
  the gate rather than of this file, and it will be true of every Kotlin function declaration line
  in every repository the gate covers. It is recorded here rather than worked around.

## Not yet classified

`MainActivity.kt`, `SleepMonitoring.kt`, the service classes and the receivers are not listed
here yet. Some of their lines are ordinary untested paths and some need a device; until each one
has been read and put in one of the two groups above, they stay in the unfinished column, where
the gate counts them.
