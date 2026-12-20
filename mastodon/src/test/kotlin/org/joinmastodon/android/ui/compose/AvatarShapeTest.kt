package org.joinmastodon.android.ui.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.CompatibilityTestApplication
import org.joinmastodon.android.ui.compose.utils.clipAvatar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35], application = CompatibilityTestApplication::class, qualifiers = "en-w393dp-h852dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AvatarShapeTest {
    @Test fun aboutTileAndComposeMaskUseSameCurveWhileLogoStillFades() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().visible().use { host ->
            val activity = host.get()
            val view = ComposeView(activity)
            val progress = mutableFloatStateOf(0f)
            view.setContent {
                Box(Modifier.size(176.dp, 88.dp)) {
                    Box(Modifier.align(Alignment.CenterStart).size(88.dp).clipAvatar().background(Color.Red))
                    Box(Modifier.align(Alignment.CenterEnd)) { AboutLogo { progress.floatValue } }
                }
            }
            activity.setContentView(view)
            val initial = render(view)
            assertTrue(view.hasComposition)
            for (x in listOf(0, 88)) {
                assertEquals(AndroidColor.TRANSPARENT, initial.getPixel(x, 0))
                assertEquals(AndroidColor.TRANSPARENT, initial.getPixel(x + 6, 6))
                assertEquals(255, AndroidColor.alpha(initial.getPixel(x + 11, 11)))
                assertEquals(255, AndroidColor.alpha(initial.getPixel(x + 44, 1)))
            }
            assertEquals(AndroidColor.RED, initial.getPixel(44, 44))
            assertEquals(AndroidColor.WHITE, initial.getPixel(132, 2))
            assertTrue((8..79).any { y -> (96..167).any { x -> initial.getPixel(x, y) != AndroidColor.WHITE && AndroidColor.alpha(initial.getPixel(x, y)) == 255 } })
            progress.floatValue = 1f
            val collapsed = render(view)
            assertEquals(AndroidColor.TRANSPARENT, collapsed.getPixel(132, 44))
            assertEquals(AndroidColor.RED, collapsed.getPixel(44, 44))
        }
    }

    private fun render(view: ComposeView): Bitmap {
        val width = View.MeasureSpec.makeMeasureSpec(176, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(88, View.MeasureSpec.EXACTLY)
        repeat(4) {
            Snapshot.sendApplyNotifications()
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            view.measure(width, height)
            view.layout(0, 0, 176, 88)
            view.viewTreeObserver.dispatchOnPreDraw()
        }
        return Bitmap.createBitmap(176, 88, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }
}
