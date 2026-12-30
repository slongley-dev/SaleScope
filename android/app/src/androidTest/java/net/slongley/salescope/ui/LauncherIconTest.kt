package net.slongley.salescope.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import net.slongley.salescope.R
import org.junit.Assert.*
import org.junit.Test

class LauncherIconTest {
    @Test fun foregroundFitsSafeZoneAndBackgroundFillsThreeMasks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val size = 108
        val foreground = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.foreground.setBounds(0, 0, size, size)
        icon.foreground.draw(Canvas(foreground))
        var coloredPixels = 0
        for (y in 0 until size) for (x in 0 until size) {
            if (Color.alpha(foreground.getPixel(x, y)) > 127) {
                val dx = x + 0.5f - 54
                val dy = y + 0.5f - 54
                assertTrue("Foreground exceeds the safe zone at $x,$y", dx * dx + dy * dy <= 33 * 33)
                coloredPixels++
            }
        }
        assertTrue(coloredPixels > 800)
        val box = RectF(18f, 18f, 90f, 90f)
        val masks = listOf(
            Path().apply { addCircle(54f, 54f, 36f, Path.Direction.CW) },
            Path().apply { addRect(box, Path.Direction.CW) },
            Path().apply { addRoundRect(box, 16f, 16f, Path.Direction.CW) },
        )
        for (mask in masks) {
            val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            canvas.clipPath(mask)
            icon.background.setBounds(0, 0, size, size)
            icon.background.draw(canvas)
            canvas.drawBitmap(foreground, 0f, 0f, null)
            assertEquals(Color.TRANSPARENT, result.getPixel(0, 0))
            assertEquals(Color.parseColor("#462A6B"), result.getPixel(54, 20))
        }
        if (Build.VERSION.SDK_INT >= 33) assertNotNull(icon.monochrome)
    }
}
