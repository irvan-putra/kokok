package com.vanipy.kokok

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bundled snoring model on a real device: TensorFlow Lite ships no desktop library, so this is
 * the only place the classifier can run. It must load, score a window into a probability, and close.
 *
 * This is the device half of the coverage story for SnoreClassifier.kt. The JVM gate cannot run it
 * and does not pretend to.
 */
@RunWith(AndroidJUnit4::class)
class YamnetSnoreClassifierTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theModelLoadsAndScoresAWindow() {
        val classifier = YamnetSnoreClassifier.open(context)
        assertNotNull("the bundled model must load on a device", classifier)
        val c = classifier!!
        try {
            // a quiet tone: a real input, not zeros, so the model actually runs its graph
            val window = FloatArray(NightNoiseModel.WINDOW) { i ->
                (Math.sin(i * 2.0 * Math.PI * 120.0 / 16000.0) * 0.2).toFloat()
            }
            val score = c.score(window)
            assertTrue("a score is a probability, got $score", score >= 0f && score <= 1f)
        } finally {
            c.close()
        }
    }

    @Test
    fun aSilentWindowScoresWithoutThrowing() {
        val classifier = YamnetSnoreClassifier.open(context)
        assertNotNull(classifier)
        val c = classifier!!
        try {
            val score = c.score(FloatArray(NightNoiseModel.WINDOW))
            assertTrue(score >= 0f && score <= 1f)
        } finally {
            c.close()
        }
    }
}
