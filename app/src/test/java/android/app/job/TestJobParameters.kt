package android.app.job

import android.content.ClipData
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle

/**
 * A JobParameters a test can hand to a JobService. The platform's constructor is package-private, so
 * this lives in the platform's own package rather than widening anything in the app.
 */
class TestJobParameters(private val id: Int = 41) : JobParameters() {
    override fun getJobId(): Int = id
    override fun getExtras(): PersistableBundle = PersistableBundle()
    override fun getTransientExtras(): Bundle = Bundle()
    override fun getTriggeredContentUris(): Array<Uri> = emptyArray()
    override fun getTriggeredContentAuthorities(): Array<String> = emptyArray()
    override fun getNetwork(): Network? = null
    override fun isOverrideDeadlineExpired(): Boolean = false
    override fun getStopReason(): Int = 0
    override fun getClipData(): ClipData? = null
    override fun getClipGrantFlags(): Int = 0
    override fun getJobNamespace(): String? = null
}
