package com.vanipy.kokok

import android.app.AlertDialog
import android.widget.EditText
import com.vanipy.kokok.FeedStore.verifyKeyset
import com.vanipy.kokok.FeedStore.lastAppliedRev
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastSyncAt
import com.vanipy.kokok.FeedStore.lastSyncStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private var historyExpanded = false
    private var soundPreview: android.media.MediaPlayer? = null
    private val previewHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stopPreviewTask = Runnable { stopSoundPreview() }
    private val soundPickerRequest = 37
    private lateinit var root: LinearLayout
    private lateinit var appBar: LinearLayout
    // Set by renderHome before anything can refresh it; see the call-site proof in the commit.
    private lateinit var alarmVolumeLabel: TextView
    private val volumeObserver = object : android.database.ContentObserver(
        android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { refreshAlarmVolume() }
    }
    private val df = SimpleDateFormat("EEE d MMM, HH:mm:ss", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlarmBootMirror.prepare(this)
        // Physical volume keys target alarm volume only while this screen is active.
        volumeControlStream = AudioManager.STREAM_ALARM
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        scroll.addView(root)
        // A small top app bar sits above the scrolling content, full width, so the title and the
        // one action have a fixed home. Its height is the M3 small app bar's 64dp.
        appBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64))
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(appBar)
        column.addView(scroll)
        setContentView(column)
        handlePairingShare(intent)
    }

    override fun onResume() {
        super.onResume()
        render()
        // Android's volume panel need not take window focus. Observe settings so
        // the visible level stays current while the user changes it there.
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
    }

    override fun onPause() {
        stopSoundPreview()
        contentResolver.unregisterContentObserver(volumeObserver)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePairingShare(intent)
    }

    private val sleepPermissionRequest = 42
    private fun sleepRefresh() { runOnUiThread { if (!isFinishing && !isDestroyed) render() } }
    internal fun enableSleep() {
        val no = SleepMonitoring.unavailable(this)
        if (no != null) { Toast.makeText(this, no, Toast.LENGTH_LONG).show(); return }
        if (!SleepMonitoring.permission(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.ACTIVITY_RECOGNITION), sleepPermissionRequest)
            return
        }
        SleepStore.setEnabled(this, true)
        SleepMonitoring.register(this) { sleepRefresh() }
        render()
    }
    /** The confirmation before the system permission dialog. Named so a test can open and answer it. */
    internal fun confirmEnableSleep(): AlertDialog =
        AlertDialog.Builder(this).setTitle("Enable estimated sleep?")
            .setMessage("Android asks for Physical activity permission. Google Play services estimates sleep from phone signals; it may return missing or delayed data. Kokok stores up to 30 windows privately after unlock plus the latest likelihood. No upload or automatic sharing by kokok. Only Copy summary puts your estimates on the clipboard. Alarms stay unchanged. You can stop and clear records here.")
            .setNegativeButton("Cancel", null).setPositiveButton("Continue") { _, _ -> enableSleep() }.show()

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == noisePermissionRequest) {
            if (NightNoiseService.permission(this)) Toast.makeText(this, "Microphone permission granted. Tap start night listening again.", Toast.LENGTH_LONG).show()
            else NightNoiseStore.setStatus(this, "Off. Microphone permission declined. Nothing was recorded.")
            render()
        }
        if (code == sleepPermissionRequest) {
            if (SleepMonitoring.permission(this)) enableSleep()
            else { SleepStore.status(this, "Off. Physical activity permission declined; alarms unchanged."); render() }
        }
    }
    private fun renderSleep() {
        root.addView(text("estimated sleep (optional)", 20f, Color.BLACK, bold = true, topPad = 32))
        root.addView(text("Google Play services uses phone light and movement to estimate sleep. Stillness in the dark is not proof of sleep. No REM, stages or medical measurement. No camera or location permission, and no alarm-time changes. The microphone is used only by the separate night noise option below. This adds a Google provider dependency, not a blanket promise about its data practices.", 14f, Color.DKGRAY))
        if (!SleepStore.unlocked(this)) {
            root.addView(text("Unlock phone to view or change sleep estimates.", 16f, Color.DKGRAY))
            return
        }
        val no = SleepMonitoring.unavailable(this)
        if (no != null) root.addView(text(no, 16f, Color.DKGRAY))
        if (SleepStore.enabled(this) && !SleepMonitoring.permission(this))
            SleepStore.status(this, "Physical activity permission missing. Sleep updates unavailable; stored estimates retained.")
        root.addView(text(SleepStore.summary(this), 14f, Color.DKGRAY).apply { setTextIsSelectable(true); tag = "sleep-summary" })
        if (no == null) root.addView(button(if (SleepStore.enabled(this)) "retry sleep subscription" else "enable sleep estimates") {
            if (SleepStore.enabled(this)) SleepMonitoring.register(this) { sleepRefresh() }
            else confirmEnableSleep()
        })
        root.addView(button("stop sleep estimates") {
            SleepStore.setEnabled(this, false)
            SleepMonitoring.unregister(this) { sleepRefresh() }
            render()
        })
        root.addView(button("copy private sleep summary") {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("kokok estimated sleep", SleepStore.summary(this)))
            Toast.makeText(this, "Sleep summary copied. Share only where you choose.", Toast.LENGTH_LONG).show()
        })
        root.addView(button("clear stored sleep estimates") {
            AlertDialog.Builder(this).setTitle("Clear sleep estimates?")
                .setMessage("Deletes only sleep records from kokok, not alarms or provider history. Stop estimates first if you do not want future updates.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear records") { _, _ -> SleepStore.clear(this); render() }.show()
        })
    }

    /**
     * The three hand-offs this screen makes to the system - the ringtone picker, the clipboard and
     * the share sheet. Any of them can refuse on a phone this app cannot see, and each refusal has
     * a message the user needs, so each sits behind a seam a test can make throw.
     */
    @Suppress("DEPRECATION")
    internal var pickSound: (Intent, Int) -> Unit = { i, r -> startActivityForResult(i, r) }
    internal var copyText: (String, String) -> Unit = { label, text ->
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }
    internal var shareText: (Intent) -> Unit = { i ->
        startActivity(Intent.createChooser(i, "phone public pairing key"))
    }
    private val noisePermissionRequest = 43
    private fun noiseRefresh() { runOnUiThread { if (!isFinishing && !isDestroyed) render() } }
    private var wantSnore = false

    /**
     * The service start, and the explanation when it does not happen, in one place: the dialog
     * calls it, and a test calls it with the start replaced, which is the only way the failure
     * this screen has to explain can be reached without a phone that refuses a foreground service.
     */
    internal var startListening: (Intent) -> Unit = { startForegroundService(it) }

    internal fun startListeningForNightNoise() {
        try {
            startListening(Intent(this, NightNoiseService::class.java).putExtra(NightNoiseService.EXTRA_SNORE, wantSnore))
        } catch (e: Exception) {
            NightNoiseStore.setStatus(this, "Could not start listening. Open kokok and try again. Nothing was recorded.")
        }
        noiseRefresh()
        root.postDelayed({ noiseRefresh() }, 1500)
    }
    private fun renderNightNoise() {
        root.addView(text("night noise levels (optional)", 20f, Color.BLACK, bold = true, topPad = 32))
        root.addView(text("Off until you start it. While on, the microphone is read only to compute one loudness number per minute (an average and a peak) on this phone. No audio is recorded or saved, nothing is uploaded, and nothing is detected unless you also tick the experimental snoring box when you start. It runs only from the moment you tap start, shows a notification, stops when you stop it, when any alarm rings, or after 10 hours. It uses some battery. Alarm times never change.", 14f, Color.DKGRAY))
        if (!NightNoiseStore.unlocked(this)) {
            root.addView(text("Unlock phone to view or change night noise levels.", 16f, Color.DKGRAY))
            return
        }
        if (!NightNoiseService.active) NightNoiseStore.closeStale(this)
        root.addView(text(NightNoiseStore.summary(this), 14f, Color.DKGRAY).apply { setTextIsSelectable(true); tag = "noise-summary" })
        if (NightNoiseService.active) {
            root.addView(button("stop night listening") {
                startService(Intent(this, NightNoiseService::class.java).setAction(NightNoiseService.ACTION_STOP))
                root.postDelayed({ noiseRefresh() }, 1500)
            })
        } else {
            root.addView(button("start night listening") {
                val snoreBox = android.widget.CheckBox(this).apply {
                    text = "Also estimate snoring (experimental)"
                    setPadding(dp(48), dp(24), dp(48), 0)
                }
                AlertDialog.Builder(this).setTitle("Start night listening?")
                    .setMessage("Android asks for Microphone permission. Kokok then reads the microphone only to compute loudness levels on this phone, one average and one peak per minute. No audio is recorded or saved and nothing is uploaded. A notification stays visible while it runs, and Android shows its microphone indicator. It stops when you stop it, when any alarm rings, or after 10 hours. Backup alarms and alarm times are not affected. Stored levels stay private on this phone until you clear them.\n\nThe box below is off unless you tick it. If ticked, a small sound model bundled in the app (YAMNet) also scores each second of sound on this phone for snoring and keeps one likelihood number per minute. Still no audio saved or sent. It was never trained on your voice and can be wrong both ways: it can miss your snoring and it can call other sounds snoring.")
                    .setView(snoreBox)
                    .setNegativeButton("Cancel", null).setPositiveButton("Start") { _, _ ->
                        wantSnore = snoreBox.isChecked
                        if (!NightNoiseService.permission(this)) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), noisePermissionRequest)
                        else startListeningForNightNoise()
                    }.show()
            })
        }
        root.addView(button("copy private night noise summary") {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("kokok night noise levels", NightNoiseStore.summary(this)))
            Toast.makeText(this, "Night noise summary copied. Share only where you choose.", Toast.LENGTH_LONG).show()
        })
        root.addView(button("clear stored night noise levels") {
            AlertDialog.Builder(this).setTitle("Clear night noise levels?")
                .setMessage("Deletes only the stored loudness numbers from kokok. Stop listening first if it is running.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear levels") { _, _ -> NightNoiseStore.clear(this); render() }.show()
        })
    }

    private fun handlePairingShare(incoming: Intent?) {
        if (incoming?.action == Intent.ACTION_SEND && incoming.type == "text/plain") {
            val value = incoming.getStringExtra(Intent.EXTRA_TEXT) ?: return
            incoming.removeExtra(Intent.EXTRA_TEXT)
            reviewPairing(value)
        }
    }

    /**
     * The pairing write, named so a test can hand the screen a store that refuses it: the branch
     * that explains "Pairing could not be saved" is otherwise reachable only by a failing disk.
     */
    internal var installPairing: (Context, PairingConfig) -> Boolean = { c, config -> PairingStore.install(c, config) }


    private fun reviewPairing(raw: String) {
        val config = try { PairingConfig.parse(raw) } catch (e: Exception) {
            // Every throw out of PairingConfig.parse carries its own message (the size check,
            // the URL checks, org.json's own messages, and the keyset checks), so the dialog
            // shows that message. A generic stand-in here would be a branch nothing can reach.
            AlertDialog.Builder(this).setTitle("Pairing not imported")
                .setMessage(e.message)
                .setPositiveButton("OK", null).show()
            return
        }
        val replacing = feedUrl.isNotEmpty()
        AlertDialog.Builder(this)
            .setTitle(if (replacing) "Replace alarm publisher?" else "Pair alarm publisher?")
            .setMessage("Only import configuration from your trusted assistant.\n\n" +
                "Host: ${Uri.parse(config.feedUrl).host}\nPublisher key id: ${config.publisherKeyId}\n\n" +
                "The next verified feed can set alarms and cancel remote alarms it omits. " +
                "Overdue alarms ring immediately. Local test alarms are not feed-managed.\n\n" +
                "Existing alarms, phone key and replay protection are kept. The new publisher must " +
                "use a revision above $lastAppliedRev. Import is not proof that an alarm is set.\n\n" +
                "Phone decryption key is held in app-private device-protected storage, " +
                "not hardware-backed key storage. Automatic phone-to-assistant receipts are not available.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Trust publisher and sync") { _, _ ->
                Thread {
                    synchronized(Sync) {
                        // Keep revision, phone key and alarms. Never clear them on re-pair.
                        val ok = installPairing(this, config)
                        if (!ok) {
                            runOnUiThread { Toast.makeText(this, "Pairing could not be saved", Toast.LENGTH_LONG).show() }
                            return@Thread
                        }
                        Sync.scheduleJob(this)
                        // runCatching, not try/catch: the failure is handled inside the call, so this
                        // line completes either way and a report can tell it ran.
                        val fetched = runCatching { firstSync(this) }
                        fetched.exceptionOrNull()?.let { e ->
                            with(FeedStore) { lastSyncStatus = "paired; first sync failed: ${e.javaClass.simpleName}" }
                        }
                    }
                    runOnUiThread { render() }
                }.start()
            }.show()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshAlarmVolume()
    }

    private fun refreshAlarmVolume() {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val current = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        alarmVolumeLabel.text = "$current / $max" + if (current == 0) " (silent)" else ""
    }

    internal enum class Section { HOME, ALARMS, REMINDERS, SOUND, SLEEP, NOISE, PAIRING, ABOUT }

    /** Which part of the screen is open. One at a time, so the screen is not one long column. */
    internal var section = Section.HOME

    /** Named so a test can open a section without hunting for its button. */
    internal fun showSection(name: String) {
        section = Section.valueOf(name.uppercase())
        render()
    }

    private fun open(s: Section) { section = s; render() }

    private fun render() {
        root.removeAllViews()
        if (section != Section.HOME) {
            root.addView(button("back", topPad = 0) { open(Section.HOME) }.apply { tag = "back" })
        }
        when (section) {
            Section.HOME -> renderHome()
            Section.ALARMS -> renderAlarms()
            Section.REMINDERS -> renderReminders()
            Section.SOUND -> renderSound()
            Section.SLEEP -> renderSleep()
            Section.NOISE -> renderNightNoise()
            Section.PAIRING -> renderPairing()
            Section.ABOUT -> renderAbout()
        }
        fillAppBar()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** The app bar: the app's name, and on the front screen the one action that changes anything. */
    private fun fillAppBar() {
        appBar.removeAllViews()
        if (section != Section.HOME) { appBar.visibility = View.GONE; return }
        appBar.visibility = View.VISIBLE
        // titleLarge 22sp.
        appBar.addView(text("kokok", 22f, Color.BLACK, topPad = 0).apply {
            setPadding(0, 0, 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        // The last sync sits immediately left of the button, at bodyMedium, so the body starts with
        // the feed sentence. It is shortened rather than clipped: see lastSyncShort.
        appBar.addView(text(lastSyncShort(), 14f, Color.rgb(73, 69, 79), topPad = 0).apply {
            setPadding(0, 0, dp(12), 0)
            maxLines = 1
            gravity = Gravity.END
        })
        // The one filled button: alarms arrive from the feed, so fetching them is what a person
        // opens this screen to do. Volume is a row, the test alarm lives in the alarms section.
        appBar.addView(button("sync now") { syncNow() })
    }

    /**
     * A section heading carries its own space above it, the same on every screen. It used to take
     * 24 on the front screen and 8 elsewhere, and those numbers reached setPadding as pixels, so on
     * a 411dp phone they were about 9dp and 3dp: the heading's gap then depended on what happened to
     * sit above it, because a row with a divider supplied some space and a paragraph or a back
     * button did not. The space belongs to the heading, so no future content can re-break it.
     */
    private fun heading(name: String) =
        text(name, 14f, Color.rgb(73, 69, 79), bold = true, topPad = 32)

    /**
     * The app bar's line: the full status is a paragraph and would crowd the title at 411dp, so the
     * bar carries the time and nothing else. Today's syncs show a clock time, older ones a date.
     */
    private fun lastSyncShort(): String {
        if (lastSyncAt <= 0) return "last sync: never"
        val today = android.text.format.DateUtils.isToday(lastSyncAt)
        val format = SimpleDateFormat(if (today) "HH:mm" else "d MMM HH:mm", Locale.US)
        return "last sync: " + format.format(Date(lastSyncAt))
    }

    private fun lastSyncLine(): String {
        val last = if (lastSyncAt > 0) df.format(Date(lastSyncAt)) else "never"
        return "last sync: $last \u2014 $lastSyncStatus"
    }

    private fun alarmRow(a: FeedStore.StoredAlarm): TextView {
        val mark = when (a.status) {
            "scheduled" -> "\u23F0"
            "fired" -> "ringing"
            else -> a.status
        }
        return text("$mark  ${df.format(Date(a.atMillis))}  ${a.label}", 16f,
            if (AlarmListGrouping.isHistory(a.status)) Color.GRAY else Color.BLACK)
    }

    /** The front: what is set, how loud it will ring, when it last synced, and where to go next. */
    private fun renderHome() {
        root.addView(text("alarms set for you from the feed; they ring fully offline once applied.", 14f, Color.DKGRAY))

        // The volume is a row like the rest: the value on the right, and the whole row opens
        // Android's alarm-volume panel without changing the volume. ADJUST_SAME asks for the
        // panel and leaves the level alone.
        val volumeRow = row("alarm volume", "", "row-volume") {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_ALARM,
                AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }
        alarmVolumeLabel = volumeRow.getChildAt(1) as TextView
        root.addView(volumeRow)
        refreshAlarmVolume()

        val stored = FeedStore.alarms(this).values.sortedBy { it.atMillis }
        val active = stored.filterNot { AlarmListGrouping.isHistory(it.status) }
        root.addView(heading("next alarms"))
        if (active.isEmpty()) root.addView(text("none scheduled. Paired alarms appear here once applied.", 16f, Color.DKGRAY))
        for (a in active.take(3)) root.addView(alarmRow(a))

        // Three groups of rows, the way a settings screen reads: the name on the left, what it
        // currently holds and where it goes on the right. Only sync above is a button, so nothing
        // down here competes with it for weight.
        group("alarms and reminders", listOf(
            row("alarms", "${active.size}", "row-alarms") { open(Section.ALARMS) },
            row("reminders", "${ReminderStore.defs(this).size}", "row-reminders") { open(Section.REMINDERS) },
        ))

        group("sound and sensing", listOf(
            row("alarm sound", "", "row-sound") { open(Section.SOUND) },
            row("sleep estimates", "", "row-sleep") { open(Section.SLEEP) },
            row("night noise", "", "row-noise") { open(Section.NOISE) },
        ))

        group("device", listOf(
            row("pairing", if (feedUrl.isEmpty()) "not paired" else "", "row-pairing") { open(Section.PAIRING) },
            row("about & limits", "", "row-about") { open(Section.ABOUT) },
        ))
    }

    /**
     * One settings row: the name on the left, its value and a chevron on the right, the whole row
     * tappable. Children are [label, value, chevron], so a caller that keeps a live value can hold
     * on to the second one and change only that.
     */
    private fun row(label: String, value: String, tag: String, onClick: () -> Unit): LinearLayout {
        // A one-line list item: 56dp minimum height, 16dp leading and trailing padding, the label
        // at bodyLarge 16sp, the value at bodyMedium 14sp, and a 24dp trailing icon slot.
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            contentDescription = label
            this.tag = tag
            setOnClickListener { onClick() }
            minimumHeight = dp(56)
            setPadding(dp(16), 0, dp(16), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        line.addView(text(label, 16f, Color.BLACK, topPad = 0).apply {
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        line.addView(text(value, 14f, Color.rgb(73, 69, 79), topPad = 0).apply {
            setPadding(0, 0, dp(8), 0)
        })
        line.addView(text("\u203A", 20f, Color.rgb(73, 69, 79), topPad = 0).apply {
            setPadding(0, 0, 0, 0)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        })
        return line
    }

    private fun syncNow() {
        Thread {
            try {
                Sync.fetchAndApply(this)
                runOnUiThread { render() }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "sync failed: ${e.message}", Toast.LENGTH_LONG).show()
                    render()
                }
            }
        }.start()
    }

    private fun renderAlarms() {
        root.addView(heading("alarms"))
        val stored = FeedStore.alarms(this).values.sortedBy { it.atMillis }
        val history = stored.filter { AlarmListGrouping.isHistory(it.status) }
        val active = stored.filterNot { AlarmListGrouping.isHistory(it.status) }
        if (active.isEmpty()) root.addView(text("none scheduled. Paired alarms appear here once applied.", 16f, Color.DKGRAY))
        for (a in active) root.addView(alarmRow(a))
        if (history.isNotEmpty()) {
            root.addView(button(if (historyExpanded) "hide alarm history (${history.size})" else "show alarm history (${history.size})") {
                historyExpanded = !historyExpanded
                render()
            }.apply { tag = "alarm-history-toggle" })
            if (historyExpanded) {
                root.addView(text("history - past dismissed, canceled or missed alarms. Kept to prevent replay until you clear them.", 14f, Color.DKGRAY))
                for (a in history) root.addView(alarmRow(a).apply { tag = "alarm-history-row" })
                root.addView(button("clear alarm history (${history.size})", topPad = 16) {
                    AlertDialog.Builder(this)
                        .setTitle("Clear alarm history?")
                        .setMessage("Permanently deletes ${history.size} past alarms (dismissed, canceled or missed). They cannot be restored. Scheduled alarms, reminders and your pairing are not touched. A cleared alarm can never ring again.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear history") { _, _ ->
                            val cleared = FeedStore.clearAlarmHistory(this)
                            historyExpanded = false
                            Toast.makeText(this, "$cleared alarms deleted", Toast.LENGTH_LONG).show()
                            render()
                        }
                        .show()
                }.apply { tag = "alarm-history-clear" })
            }
        }
        root.addView(button("test alarm (rings in 60 s)", topPad = 24) {
            val id = "local-${System.currentTimeMillis()}"
            val at = System.currentTimeMillis() + 60_000
            val alarms = FeedStore.alarms(this)
            alarms[id] = FeedStore.StoredAlarm(id, "test alarm", at, 1, "scheduled", local = true)
            FeedStore.saveAlarms(this, alarms)
            Scheduler.schedule(this, FeedModel.Alarm(id, "test alarm", at, 1))
            Toast.makeText(this, "test alarm set for one minute from now", Toast.LENGTH_LONG).show()
            render()
        })
    }

    private fun renderSound() {
        root.addView(heading("alarm sound"))
        root.addView(text(AlarmSound.label(this), 16f, Color.DKGRAY).apply { tag = "alarm-sound-label" })
        root.addView(text("Only kokok uses this choice. The phone default stays in use until you choose another sound. Preview plays for up to 10 seconds at your existing alarm volume, without changing any alarm.", 14f, Color.DKGRAY))
        root.addView(button("preview alarm sound (up to 10 s)") { previewSound() })
        root.addView(button("stop sound preview") { stopSoundPreview() })
        root.addView(button("choose alarm sound") {
            stopSoundPreview()
            try {
                val picker = Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, android.media.RingtoneManager.TYPE_ALARM)
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, AlarmSound.playbackUri(this@MainActivity))
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose kokok alarm sound")
                }
                pickSound(picker, soundPickerRequest)
            } catch (e: Exception) {
                Toast.makeText(this, "Sound chooser unavailable. Current sound kept.", Toast.LENGTH_LONG).show()
            }
        })
        root.addView(button("use phone default alarm sound") {
            stopSoundPreview()
            AlarmSound.useDefault(this)
            render()
        })
    }

    private fun renderPairing() {
        root.addView(heading("pairing"))
        root.addView(text(if (feedUrl.isEmpty()) "not paired" else "publisher configured; check last sync and alarm list", 16f, Color.DKGRAY))
        root.addView(text("Paste the non-secret pairing JSON from your trusted assistant, or share it to kokok. No password or private key belongs here.", 16f, Color.DKGRAY))
        val pairingInput = EditText(this).apply {
            hint = "pairing JSON (feedUrl + verifyKeyset)"
            minLines = 3
            maxLines = 6
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(65536))
        }
        root.addView(pairingInput)
        root.addView(button(if (feedUrl.isEmpty()) "review pairing" else "review replacement pairing") {
            reviewPairing(pairingInput.text.toString())
        })
        root.addView(text("phone public pairing key", 18f, Color.BLACK, bold = true, topPad = 24))
        root.addView(text("Public information only. Long-press the text below and select all to copy. Your private decryption key stays on this phone.", 16f, Color.DKGRAY))
        val publicKey = try { Keys.publicKeysetJson(this) } catch (e: Exception) { null }
        val publicKeyView = text(publicKey ?: "Public key unavailable. Existing keys and alarms were kept. Close and reopen kokok to retry; do not clear app data.", 14f, Color.DKGRAY).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            tag = "phone-public-key"
        }
        root.addView(publicKeyView)
        root.addView(button("copy phone public pairing key") {
            if (publicKey != null) {
                try {
                    copyText("phone public pairing key", publicKey)
                    Toast.makeText(this, "public pairing key copied", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Long-press the public text above to copy it", Toast.LENGTH_LONG).show()
                }
            } else Toast.makeText(this, "Public key unavailable; existing phone data kept", Toast.LENGTH_LONG).show()
        })
        root.addView(button("share phone public pairing key") {
            if (publicKey != null) {
                try {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, publicKey)
                    }
                    shareText(send)
                } catch (e: Exception) {
                    Toast.makeText(this, "Share unavailable. Copy the public text above instead.", Toast.LENGTH_LONG).show()
                }
            } else Toast.makeText(this, "Public key unavailable; existing phone data kept", Toast.LENGTH_LONG).show()
        })
    }

    /** The system state this app depends on, the manual sync, and the release check. */
    private fun renderAbout() {
        root.addView(text("kokok ${BuildConfig.VERSION_NAME}", 14f, Color.rgb(73, 69, 79)))
        root.addView(heading("setup"))
        root.addView(text("android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", 16f, Color.DKGRAY))

        val exactOk = if (Build.VERSION.SDK_INT >= 31)
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms() else true
        root.addView(checkRow("exact alarms", exactOk))
        if (!exactOk) {
            // exactOk can only be false from API 31 up: below it the value above is forced true,
            // so the version test that used to sit here could never decide anything.
            root.addView(button("open exact alarm settings") {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            })
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val fsiOk = if (Build.VERSION.SDK_INT >= 34) nm.canUseFullScreenIntent() else true
        root.addView(checkRow("full-screen alarm", fsiOk))
        if (!fsiOk) {
            // same shape as the exact-alarm row: below API 34 fsiOk is forced true.
            root.addView(button("open full-screen intent settings") {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:$packageName")))
            })
        }

        val notifOk = if (Build.VERSION.SDK_INT >= 33) nm.areNotificationsEnabled() else true
        root.addView(checkRow("notifications", notifOk))

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        root.addView(text(
            if (batteryOk) "battery optimization excluded"
            else "battery optimization active (usually fine for alarms; only change if syncs look late)",
            16f, Color.DKGRAY))
        if (!batteryOk) {
            root.addView(button("exclude from battery optimization (optional)") {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            })
        }

        root.addView(text(lastSyncLine(), 14f, Color.GRAY))
        root.addView(button("sync now", topPad = 24) { syncNow() })

        root.addView(button("check for update", topPad = 24) {
            Thread { checkForUpdateThenTell(BuildConfig.VERSION_NAME) }.start()
        })
        root.addView(text("kokok keeps alarms on this phone, rings them offline, and never raises the alarm volume. Sleep estimates come from Google Play services and can be missing or late; night noise is loudness only, never audio. No upload of either without you copying or sharing it.", 14f, Color.DKGRAY))
    }

    /**
     * The release check, named so a test can answer it without this app calling github.com: no run
     * of this repository's checks may reach an external site.
     */
    internal var checkForUpdate: (String, String) -> UpdateChecker.Update? =
        { version, url -> UpdateChecker.check(version, url) }
    /**
     * The update check, off the main thread: named and given its version so a test can call it
     * directly with its own answer instead of starting a thread and waiting for it. What it does
     * is unchanged; the button above starts it on a thread exactly as before.
     */
    internal fun checkForUpdateThenTell(version: String) {
        val u = try { checkForUpdate(version, UpdateChecker.RELEASES_API) } catch (e: Exception) { null }
        runOnUiThread {
            if (u == null) Toast.makeText(this, "no newer release found", Toast.LENGTH_SHORT).show()
            else {
                Toast.makeText(this, "downloading kokok ${u.version}", Toast.LENGTH_LONG).show()
                UpdateChecker.downloadAndPromptInstall(this, u)
            }
        }
    }


    private fun renderReminders() {
        root.addView(text("reminders", 20f, Color.BLACK, bold = true, topPad = 32))
        root.addView(text("recurring, from the feed. A timed reminder notifies with \"again in N min\" and \"done\"; a check-in counts the days in a row and shows the time left today; a quota counts what is collected before its window closes. Swiping the notification away brings it back later today. A reminder found late still fires, same day only.", 14f, Color.DKGRAY))
        val defs = ReminderStore.defs(this).values.sortedBy { it.timeString() }
        if (defs.isEmpty()) {
            root.addView(text("none in the feed. Reminders your assistant publishes appear here once applied.", 16f, Color.DKGRAY))
            return
        }
        val now = System.currentTimeMillis()
        val tz = java.util.TimeZone.getDefault()
        val today = ReminderModel.dateString(now, tz)
        for (def in defs) {
            val state = ReminderStore.state(this, def.id)
            val next = ReminderModel.nextFireMillis(def, state, now, tz)
            val status = when {
                state.doneDates.contains(today) -> "done today"
                state.awaitingDate == today && state.snoozeUntilMillis > now ->
                    "again " + SimpleDateFormat("HH:mm", Locale.US).format(Date(state.snoozeUntilMillis))
                state.awaitingDate == today -> "waiting for you"
                else -> ""
            }
            val nextText = if (next > 0) df.format(Date(next)) else "no upcoming occurrence"
            val bell = if (def.ring) "\u23F0" else "\uD83D\uDD14"
            // a check-in and a quota have a delivery hour, not an appointment, so the hour is
            // not printed for them: what they are worth is the useful line
            val line = when {
                // no "next:" for a check-in: when it arrives is delivery, not an appointment
                def.isCheckin -> "$bell  ${def.label} — " +
                    ReminderModel.streak(state.doneDates, now, tz) + "-day run"
                def.isQuota -> "$bell  ${def.label} — " +
                    ReminderModel.quotaCount(state.doneDates, def.windowStart, def.windowEnd) +
                    " of ${def.target}, closes ${def.windowEnd}"
                else -> "$bell  ${def.timeString()}  ${def.label} — next: $nextText"
            }
            root.addView(text(line + (if (status.isNotEmpty()) " ($status)" else ""), 16f, Color.BLACK))
        }
    }

    private fun stopSoundPreview() {
        previewHandler.removeCallbacks(stopPreviewTask)
        soundPreview?.let { try { it.stop() } catch (e: Exception) {} ; it.release() }
        soundPreview = null
    }

    /** The preview player, named so a test can hand the screen one whose error listener it can call. */
    internal var newPreviewPlayer: () -> android.media.MediaPlayer = { android.media.MediaPlayer() }

    private fun previewSound() {
        stopSoundPreview()
        if (AlarmRinger.isRinging()) {
            Toast.makeText(this, "Dismiss or snooze the ringing alarm first", Toast.LENGTH_LONG).show()
            return
        }
        val player = newPreviewPlayer()
        soundPreview = player
        try {
            player.setDataSource(this, AlarmSound.playbackUri(this))
            player.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            player.setOnCompletionListener { stopSoundPreview() }
            player.setOnErrorListener { _, _, _ ->
                stopSoundPreview()
                Toast.makeText(this, "Preview failed. Choose an available device alarm sound.", Toast.LENGTH_LONG).show()
                true
            }
            player.prepare()
            player.start()
            android.util.Log.i("KokokAlarmAudio", "preview playback started")
            previewHandler.postDelayed(stopPreviewTask, 10_000)
        } catch (e: Exception) {
            stopSoundPreview()
            Toast.makeText(this, "Preview unavailable. Current sound and alarm data kept.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Android Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != soundPickerRequest || resultCode != RESULT_OK) return
        @Suppress("DEPRECATION")
        val uri = data?.getParcelableExtra<Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (uri != null) {
            try {
                if (uri == android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM))
                    AlarmSound.useDefault(this) else AlarmSound.save(this, uri)
            } catch (e: Exception) {
                Toast.makeText(this, "Sound not changed. Choose a device alarm sound.", Toast.LENGTH_LONG).show()
            }
        }
        render()
    }

    private fun checkRow(label: String, ok: Boolean): View =
        text(if (ok) "\u2713 $label allowed" else "\u2717 $label NOT allowed",
            16f, if (ok) Color.rgb(0, 120, 60) else Color.rgb(180, 30, 30))

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, topPad: Int = 16): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            // topPad and the 8 below arrive as dp numbers and are converted here, once, so every
            // caller can keep saying "16" and mean 16dp rather than 16 pixels.
            setPadding(0, dp(topPad), 0, dp(8))
        }

    /**
     * A filled button: the app's own colour, pill shaped, 40dp tall, 24dp horizontal padding, the
     * label at labelLarge 14sp. The one place a filled button is used is the single primary action.
     */
    private fun button(label: String, topPad: Int = 8, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(getColor(R.color.kokok_primary))
            }
            setPadding(dp(24), 0, dp(24), 0)
            setOnClickListener { onClick() }
            // A button made here has no parent yet, so its layout params are null: the margin has to
            // be given to it rather than read back off it, or the gap never appears.
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(40),
            ).apply { topMargin = dp(topPad) }
        }

    /** A divider inside a group: 1dp, inset to the row content on both sides. */
    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.rgb(224, 224, 224))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1),
        ).apply { marginStart = dp(16); marginEnd = dp(16) }
    }

    /** A header and its rows, with inset dividers between rows and none after the last. */
    private fun group(header: String, rows: List<View>) {
        root.addView(heading(header))
        rows.forEachIndexed { index, row ->
            root.addView(row)
            if (index < rows.size - 1) root.addView(divider())
        }
    }

    companion object {
        /**
         * The first sync after a pairing. It lives here rather than on the instance because the
         * pairing path starts when the activity is created from a share intent: a test that wants
         * to answer it has to be able to do so before that, or the real sync runs first and the
         * test measures a race instead of the arm it names. Defaults to the real call.
         */
        @Volatile
        internal var firstSync: (Context) -> Unit = { c -> Sync.fetchAndApply(c) }
    }
}
