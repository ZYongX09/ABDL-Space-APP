package org.joinmastodon.android.ui.compose.navigation

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import org.joinmastodon.android.CompatibilityTestApplication
import org.joinmastodon.android.MastodonApp
import org.joinmastodon.android.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.function.IntConsumer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "zh-rCN-w393dp-h852dp-mdpi", application = CompatibilityTestApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class HomeLiquidToolbarMenuInteractionTest {
	@get:Rule val compose = createComposeRule()
	private lateinit var toolbar: HomeLiquidToolbarController
	private val actions = mutableListOf<Int>()
	private var originalFontScale = 1f

	@Before fun setUp() {
		MastodonApp.context = RuntimeEnvironment.getApplication()
		originalFontScale = MastodonApp.context.resources.configuration.fontScale
	}

	@After fun restoreFontScale() {
		RuntimeEnvironment.setFontScale(originalFontScale)
	}

	private fun mountToolbar(fontScale: Float = 1f, rtl: Boolean = false) {
		RuntimeEnvironment.setFontScale(fontScale)
		compose.setContent {
			AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
				toolbar = HomeLiquidToolbarController(context, IntConsumer {}, Runnable {}, Runnable {}, IntConsumer { actions.add(it) })
				toolbar.setComposeMenu(org.joinmastodon.android.fragments.HomeFragment.composeMenuItems(context))
				toolbar.view.apply { layoutDirection = if(rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
			})
		}
		compose.waitForIdle()
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [28], qualifiers = "zh-rCN-w320dp-h720dp-mdpi")
	fun collapsedActionsKeepAnEightDpGapEvenWithALongLeadingLabel() {
		mountToolbar()
		val longTitle = "A long timeline title that must not cover the actions"
		selectTitle(longTitle)
		assertTrue(titleLayout(longTitle).isLineEllipsized(0))
		assertEquals(8f, actionBounds(R.string.new_post).left - leadingBounds().right, 1f)
		for(showNewPosts in listOf(false, true)) {
			compose.runOnIdle { toolbar.setShowNewPosts(showNewPosts) }
			compose.waitForIdle()
			val composeButton = actionBounds(R.string.new_post)
			val moreButton = actionBounds(R.string.more_options)
			val density = toolbar.view.resources.displayMetrics.density
			assertEquals(48 * density, composeButton.width, 1f)
			assertEquals(48 * density, moreButton.width, 1f)
			assertEquals(48 * density, composeButton.height, 1f)
			assertEquals(composeButton.top, moreButton.top, 1f)
			assertEquals(8 * density, moreButton.left - composeButton.right, 1f)
		}
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [28])
	fun collapsedTitleGrowsForTheFullNameAndShrinksAfterSelection() {
		mountToolbar()
		val short = "首页"
		val longer = "宝宝新天地"
		selectTitle(short)
		val compactWidth = leadingBounds().width
		assertFalse(titleLayout(short).isLineEllipsized(0))
		selectTitle(longer)
		assertFalse(titleLayout(longer).isLineEllipsized(0))
		assertTrue(leadingBounds().width > compactWidth)
		compose.runOnIdle { toolbar.setShowNewPosts(true) }
		val newPosts = toolbar.view.context.getString(R.string.see_new_posts)
		assertFalse(titleLayout(newPosts).isLineEllipsized(0))
		compose.runOnIdle { toolbar.setShowNewPosts(false) }
		assertFalse(titleLayout(longer).isLineEllipsized(0))
		selectTitle(short)
		assertEquals(compactWidth, leadingBounds().width, 1f)
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [28], qualifiers = "ar-ldrtl-w640dp-h852dp-mdpi")
	fun enlargedRtlTitleCanUseMoreThanTheOldWidthLimit() {
		mountToolbar(fontScale = 1.6f, rtl = true)
		val title = "متابعون ".repeat(4).trimEnd()
		selectTitle(title)
		val layout = titleLayout(title)
		assertEquals(1.6f, layout.layoutInput.density.fontScale, .01f)
		assertFalse(layout.isLineEllipsized(0))
		val leading = leadingBounds()
		val composeButton = actionBounds(R.string.new_post)
		val moreButton = actionBounds(R.string.more_options)
		assertTrue(leading.width > 260f)
		assertTrue(leading.left - composeButton.right >= 7f)
		assertEquals(8f, composeButton.left - moreButton.right, 1f)
		assertEquals(toolbar.view.width - 12f, leading.right, 1f)
		tap(leading.center.x, leading.center.y)
		compose.runOnIdle { assertTrue(toolbar.hasBackAction()); toolbar.closeMenu() }
		assertFalse(titleLayout(title).isLineEllipsized(0))
	}

	@Test fun allRenderedRowsDispatchTheirActionWithAndWithoutStatusInset() {
		mountToolbar()
		for(inset in listOf(0, 72)) {
			for(item in org.joinmastodon.android.fragments.HomeFragment.composeMenuItems(toolbar.view.context)) {
				val title = item.title
				val id = item.id
				openCompose(inset)
				// Use the actual rendered text position, but dispatch through the outer View gate.
				val center = composeRowCenter(title)
				if (id == R.id.compose_novel) compose.runOnIdle {
					assertEquals(R.drawable.ic_novel_rebuilt, item.iconRes)
					assertTrue("The actual liquid row paints the unified novel drawable",
						imageViews(toolbar.view).any { it.drawable != null && org.robolectric.Shadows.shadowOf(it.drawable).createdFromResId == R.drawable.ic_novel_rebuilt && it.isAttachedToWindow })
				}
				tap(center.x, center.y)
				compose.runOnIdle {
					assertEquals(id, actions.lastOrNull())
					assertFalse(toolbar.onBackPressed())
				}
			}
		}
		assertEquals(10, actions.size)
	}

	@Test fun outsideTapDismissesWithoutActivatingRow() {
		mountToolbar()
		openCompose(72)
		tap(1f, 1f)
		compose.runOnIdle {
			assertTrue(actions.isEmpty())
			assertFalse(toolbar.onBackPressed())
		}
	}

	@Test fun dragJustBelowSecondRowStartSelectsSecondRow() {
		mountToolbar()
		openCompose(72)
		val first = composeRowCenter(toolbar.view.context.getString(R.string.compose_menu_post))
		val density = toolbar.view.resources.displayMetrics.density
		val secondRowY = 72 + (ToolbarMenuGeometry.TOP_OFFSET_DP + ToolbarMenuGeometry.CONTENT_TOP_PADDING_DP + ToolbarMenuGeometry.ROW_HEIGHT_DP + 2) * density
		compose.runOnIdle {
			val downTime = SystemClock.uptimeMillis()
			dispatch(MotionEvent.ACTION_DOWN, first.x, first.y, downTime, downTime)
			dispatch(MotionEvent.ACTION_MOVE, first.x, secondRowY, downTime, downTime + 300)
			dispatch(MotionEvent.ACTION_UP, first.x, secondRowY, downTime, downTime + 600)
		}
		compose.waitForIdle()
		assertEquals(listOf(R.id.compose_friend_request), actions)
	}

	private fun setTitle(title: String) {
		toolbar.setTimelines(listOf(HomeToolbarTimeline(0, title, R.drawable.ic_fluent_home_24_regular)), 0)
	}

	private fun selectTitle(title: String) {
		compose.runOnIdle { setTitle(title) }
		compose.waitForIdle()
	}

	private fun leadingBounds() = compose.onNodeWithTag("home-liquid-leading", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

	private fun titleLayout(title: String): TextLayoutResult {
		val layouts = mutableListOf<TextLayoutResult>()
		compose.onNodeWithTag("home-liquid-leading-title", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
			assertTrue(it(layouts))
		}
		return layouts.single().also { assertEquals(title, it.layoutInput.text.text) }
	}

	private fun composeRowCenter(title: String): Offset {
		// The collapsed overflow glass also composes a clipped copy of the active page.
		// Select the full-width row in the compose glass, not that hidden semantics copy.
		val density = toolbar.view.resources.displayMetrics.density
		val rows = compose.onAllNodesWithText(title).fetchSemanticsNodes().filter {
			abs(it.boundsInRoot.width - 200 * density) < density
		}
		assertEquals("Exactly one full-width compose row must be rendered", 1, rows.size)
		return rows.single().boundsInRoot.center
	}

	private fun imageViews(view: android.view.View): List<android.widget.ImageView> = buildList {
		if (view is android.widget.ImageView) add(view)
		if (view is android.view.ViewGroup) repeat(view.childCount) { addAll(imageViews(view.getChildAt(it))) }
	}

	private fun actionBounds(label: Int) = compose.onNodeWithContentDescription(toolbar.view.context.getString(label))
		.fetchSemanticsNode().boundsInRoot

	private fun openCompose(inset: Int) {
		compose.runOnIdle { toolbar.setStatusBarInset(inset) }
		compose.waitForIdle()
		val center = actionBounds(R.string.new_post).center
		tap(center.x, center.y)
	}

	private fun tap(x: Float, y: Float) {
		compose.runOnIdle {
			val time = SystemClock.uptimeMillis()
			dispatch(MotionEvent.ACTION_DOWN, x, y, time, time)
			dispatch(MotionEvent.ACTION_UP, x, y, time, time + 100)
		}
		compose.waitForIdle()
	}

	private fun dispatch(action: Int, x: Float, y: Float, downTime: Long, time: Long) {
		val event = MotionEvent.obtain(downTime, time, action, x, y, 0)
		try { toolbar.view.dispatchTouchEvent(event) } finally { event.recycle() }
	}
}
