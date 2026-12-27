package com.vanipy.kokok

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * What the screen looks like on a phone. The window as a person sees it, and the whole scrollable
 * column underneath it, written as PNGs the workflow pulls off the device and uploads, so a change
 * to the screen can be looked at rather than described.
 */
@RunWith(AndroidJUnit4::class)
class ScreenShotDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    // The app's own files directory, not the external one: adb's shell cannot traverse
    // Android/data on this API level, so the workflow reads these through run-as instead.
    private fun dir(): File = File(context.filesDir, "screenshots").apply { mkdirs() }

    private fun save(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        FileOutputStream(File(dir(), name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$name has to be written", File(dir(), name).length() > 0)
    }

    private fun scrollOf(root: View): ScrollView? {
        if (root is ScrollView) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) scrollOf(root.getChildAt(i))?.let { return it }
        return null
    }

    @Test
    fun theAlarmScreenIsWrittenAsTwoImages() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // No waitForIdleSync here: onActivity already runs on the app's main thread, and
                // that call refuses to be made from it.
                save(activity.window.decorView, "home.png")

                val scroll = scrollOf(activity.findViewById<View>(android.R.id.content))
                    ?: throw AssertionError("the screen has no scroll view to capture")
                val column = scroll.getChildAt(0)
                // The whole column, not just the part that fits: that length is the thing being
                // looked at. It is drawn in page-sized slices, because one bitmap that tall is
                // tens of megabytes and the app gets killed drawing it.
                column.measure(
                    View.MeasureSpec.makeMeasureSpec(scroll.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
                column.layout(0, 0, column.measuredWidth, column.measuredHeight)
                val pageHeight = 1600
                var y = 0
                var page = 0
                while (y < column.measuredHeight) {
                    val h = minOf(pageHeight, column.measuredHeight - y)
                    val slice = Bitmap.createBitmap(column.measuredWidth, h, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(slice)
                    canvas.translate(0f, -y.toFloat())
                    column.draw(canvas)
                    FileOutputStream(File(dir(), "home-full-$page.png")).use {
                        slice.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    slice.recycle()
                    y += h
                    page++
                }
            }
        }
    }
}
