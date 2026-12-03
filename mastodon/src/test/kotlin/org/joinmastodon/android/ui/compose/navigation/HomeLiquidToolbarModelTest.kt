package org.joinmastodon.android.ui.compose.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLiquidToolbarModelTest {
	@Test
	fun liquidModeKeepsOnlyComposeAndOverflowActions() {
		assertEquals(
			listOf(HomeToolbarAction.COMPOSE, HomeToolbarAction.OVERFLOW),
			liquidToolbarActions(),
		)
	}

	@Test
	fun reminderStateOnlyBadgesOverflowAndMatchingMenuRows() {
		val state = homeToolbarReminderState(
			hasUnreadAnnouncements = true,
			hasUpdate = false,
		)
		assertTrue(state.overflowBadged)
		assertTrue(state.announcementsBadged)
		assertFalse(state.settingsBadged)
	}

	@Test
	fun newPostsReplacesTimelineLabelWithoutChangingTimelineSelection() {
		val state = HomeLiquidToolbarState(
			selectedTimeline = 2,
			showNewPosts = true,
			menuPage = HomeToolbarMenuPage.NONE,
		)
		assertEquals(HomeToolbarLeadingMode.NEW_POSTS, state.leadingMode)
		assertEquals(2, state.selectedTimeline)
	}

	@Test
	fun listAndHashtagPagesStayInsideTheAnchoredMenu() {
		assertEquals(HomeToolbarMenuPage.LISTS, HomeToolbarMenuPage.ROOT.openLists())
		assertEquals(HomeToolbarMenuPage.HASHTAGS, HomeToolbarMenuPage.ROOT.openHashtags())
		assertEquals(HomeToolbarMenuPage.ROOT, HomeToolbarMenuPage.LISTS.back())
	}

	@Test
	fun toolbarVisualsStayReadableAndTransparentWithoutFrostedBlur() {
		val spec = homeLiquidToolbarVisualSpec()
		assertEquals(18, spec.titleTextSp)
		assertEquals(17, spec.menuTextSp)
		assertEquals(18, spec.blurRadiusDp)
		assertTrue(spec.surfaceAlpha <= 0.25f)
	}

	@Test
	fun openMenuExpandsCaptureBelowTheToolbar() {
		assertEquals(72, homeToolbarCaptureHeightDp(menuOpen = false))
		assertEquals(520, homeToolbarCaptureHeightDp(menuOpen = true))
	}

	@Test
	fun toolbarMotionUsesAResponsiveUnderdampedSpring() {
		val motion = homeLiquidToolbarMotionSpec()
		assertTrue(motion.dampingRatio < 1f)
		assertTrue(motion.dampingRatio >= 0.7f)
		assertTrue(motion.stiffness >= 350f)
	}

	@Test
	fun toolbarExpansionHasOneVisibleRebound() {
		val motion = homeLiquidToolbarMotionSpec()
		assertEquals(0.72f, motion.dampingRatio, 0f)
		assertEquals(520f, motion.stiffness, 0f)
	}

	@Test
	fun toolbarReusesBottomGlassBloomOutline() {
		val outline = homeLiquidToolbarOutlineSpec()
		assertEquals(1f, outline.widthDp, 0f)
		assertEquals(2f, outline.innerBlurRadiusDp, 0f)
		assertTrue(outline.dualPeak)
	}

	@Test
	fun collapsedLeadingWidthTracksMeasuredTitleWithinBounds() {
		val mdpi = { dp: Int -> dp }
		val narrow = homeToolbarLeadingMaxWidthPx(320, mdpi)
		val wide = homeToolbarLeadingMaxWidthPx(640, mdpi)
		assertEquals(184, narrow)
		assertEquals(96, homeToolbarCollapsedWidthPx(10, true, narrow, mdpi))
		assertEquals(180, homeToolbarCollapsedWidthPx(100, true, narrow, mdpi))
		assertEquals(156, homeToolbarCollapsedWidthPx(100, false, narrow, mdpi))
		assertEquals(narrow, homeToolbarCollapsedWidthPx(300, true, narrow, mdpi))
		assertEquals(380, homeToolbarCollapsedWidthPx(300, true, wide, mdpi))
		assertEquals(0, homeToolbarLeadingMaxWidthPx(100, mdpi))
	}

	@Test
	fun collapsedWidthUsesRoundedSlotsAtFractionalDensity() {
		val density = { dp: Int -> (dp * 1.39f + .5f).toInt() }
		val max = homeToolbarLeadingMaxWidthPx(500, density)
		assertEquals(310, max)
		assertEquals(211, homeToolbarCollapsedWidthPx(100, true, max, density))
		assertEquals(178, homeToolbarCollapsedWidthPx(100, false, max, density))
	}

	@Test
	fun backClosesVisibleOrPendingMenuBeforeNavigation() {
		assertTrue(shouldConsumeToolbarBack(menuVisible = true, menuPending = false))
		assertTrue(shouldConsumeToolbarBack(menuVisible = false, menuPending = true))
		assertFalse(shouldConsumeToolbarBack(menuVisible = false, menuPending = false))
	}

	@Test
	fun collapsedLeadingGlassUsesClickWithoutDragRecognizer() {
		assertFalse(shouldInstallToolbarDragRecognizer(isLeading = true))
		assertTrue(shouldInstallToolbarDragRecognizer(isLeading = false))
	}

	@Test
	fun expandedGlassAlwaysRendersAboveTheCollapsedPeer() {
		assertEquals(2f, toolbarGlassZIndex(isExpanded = true), 0f)
		assertEquals(1f, toolbarGlassZIndex(isExpanded = false), 0f)
	}
}
