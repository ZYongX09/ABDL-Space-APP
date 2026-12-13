package org.joinmastodon.android.ui.compose.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.widget.ImageView
import android.widget.FrameLayout
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.joinmastodon.android.GlobalUserPreferences.LiquidGlassStyle
import org.joinmastodon.android.R
import org.joinmastodon.android.ui.glass.coloros.ColorOsHomeToolbar
import org.joinmastodon.android.ui.glass.coloros.ColorOsMenuBackHandle
import org.joinmastodon.android.ui.compose.AppState
import org.joinmastodon.android.ui.compose.LocalAppState
import org.joinmastodon.android.ui.compose.MiuixAppTheme
import org.joinmastodon.android.ui.compose.navigation.liquid.lens
import org.joinmastodon.android.ui.compose.navigation.liquid.iosIndicatorSpecular
import org.joinmastodon.android.ui.compose.navigation.liquid.rememberGravityRotatedHighlight
import org.joinmastodon.android.ui.compose.navigation.liquid.vibrancy
import org.joinmastodon.android.ui.compose.ui.isInDarkTheme
import org.joinmastodon.android.ui.glass.hyperos.HyperOsActionSpacing
import org.joinmastodon.android.ui.glass.hyperos.HyperOsGlassTheme
import org.joinmastodon.android.ui.glass.hyperos.HyperOsHeader
import org.joinmastodon.android.ui.glass.hyperos.HyperOsHeaderButtonSize
import org.joinmastodon.android.ui.glass.hyperos.HyperOsHeaderEdge
import org.joinmastodon.android.ui.glass.hyperos.HyperOsHeaderHeight
import org.joinmastodon.android.ui.glass.hyperos.NativeGlassBackdrop
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassIconButton
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassIconDropdownMenu
import org.joinmastodon.android.ui.glass.hyperos.glass.glassPopupAnchor
import org.joinmastodon.android.ui.glass.hyperos.glass.glassPopupAnchorContent
import org.joinmastodon.android.ui.glass.hyperos.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.function.IntConsumer
import java.util.function.Consumer
import kotlin.math.hypot

data class HomeToolbarTimeline(
	val id: Int,
	val title: String,
	@DrawableRes val iconRes: Int,
)

data class HomeToolbarMenuItem(
	val id: Int,
	val title: String,
	@DrawableRes val iconRes: Int,
)

private const val TOOLBAR_MENU_WIDTH_DP = 248
private const val COMPOSE_MENU_WIDTH_DP = 200
// Use the same end inset as More for the expanded panel without moving the closed button into its space.
private const val COMPOSE_ALIGNMENT_BIAS = 1f - 2f * (TOOLBAR_ACTION_SIZE_DP + TOOLBAR_ACTION_GAP_DP) / (COMPOSE_MENU_WIDTH_DP - TOOLBAR_ACTION_SIZE_DP)

data class HomeToolbarComposeMenuItem @JvmOverloads constructor(
	val id: Int,
	val title: String,
	val icon: androidx.compose.ui.graphics.vector.ImageVector,
	@DrawableRes val iconRes: Int? = null,
)

class HomeLiquidToolbarController @JvmOverloads constructor(
	context: Context,
	private val onTimelineSelected: IntConsumer,
	private val onNewPosts: Runnable,
	private val onCompose: Runnable,
	private val onMenuItem: IntConsumer,
	private val style: LiquidGlassStyle = LiquidGlassStyle.IOS,
) {
	private val hyperOs = style == LiquidGlassStyle.HYPEROS
	private val colorOs = style == LiquidGlassStyle.COLOROS
	private val colorOsBack = ColorOsMenuBackHandle()
	private var scrollOffsetState by mutableIntStateOf(0)
	private val backdrop = ViewBitmapBackdrop()
	private var hardwareBackdropState by mutableStateOf<NativeGlassBackdrop?>(null)
	private var contentScrolledState by mutableStateOf(false)
	private val leadingWindowOrigin = IntArray(2)
	private var statusBarInsetState by mutableIntStateOf(0)
	private var timelinesState by mutableStateOf(emptyList<HomeToolbarTimeline>())
	private var selectedTimelineState by mutableIntStateOf(0)
	private var showNewPostsState by mutableStateOf(false)
	private var remindersState by mutableStateOf(homeToolbarReminderState(false, false))
	private var rootMenuState by mutableStateOf(emptyList<HomeToolbarMenuItem>())
	private var composeMenuState by mutableStateOf(emptyList<HomeToolbarComposeMenuItem>())
	private var listsState by mutableStateOf(emptyList<HomeToolbarMenuItem>())
	private var hashtagsState by mutableStateOf(emptyList<HomeToolbarMenuItem>())
	private var menuPageState by mutableStateOf(HomeToolbarMenuPage.NONE)
	private var pendingMenuPageState by mutableStateOf(HomeToolbarMenuPage.NONE)
	private var highlightedMenuIndexState by mutableStateOf<Int?>(null)
	private var menuOpenListener: Consumer<Boolean>? = null
	private var backStateListener: Runnable? = null
	private var contentTouchTarget: View? = null
	private var outsideGestureDown: MotionEvent? = null
	private var forwardingOutsideGesture = false
	private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
	private val leadingGlassBounds = RectF()
	private val glassCoordinates = arrayOfNulls<LayoutCoordinates>(3)
	private var toolbarLayoutDirection = LayoutDirection.Ltr
	/** The leading pill is dispatched by the full-screen host, so its press feeds this channel. */
	internal val leadingPress = GlassPressInput()
	private var leadingGlassTouch = false
	private var leadingGlassLongPress = false
	private var leadingGlassMoved = false
	private var leadingGlassDownX = 0f
	private var leadingGlassDownY = 0f
	private var leadingGlassVelocityTracker: VelocityTracker? = null
	private val minimumFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
	private val markLeadingLongPress = Runnable {
		if(leadingGlassTouch) {
			leadingGlassLongPress = true
			if(!showNewPostsState)
				requestMenu(HomeToolbarMenuPage.TIMELINES)
		}
	}

	private val composeView = ComposeView(context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
		setContent {
			CompositionLocalProvider(LocalAppState provides AppState()) {
				when (style) {
					LiquidGlassStyle.HYPEROS -> HyperOsGlassTheme { HardwareToolbarContent() }
					LiquidGlassStyle.COLOROS -> MiuixAppTheme { HardwareToolbarContent() }
					LiquidGlassStyle.IOS -> MiuixAppTheme { ToolbarContent() }
				}
			}
		}
	}
	val view = object : FrameLayout(context) {
		override fun dispatchTouchEvent(event: MotionEvent): Boolean {
			if(leadingGlassTouch && event.actionMasked!=MotionEvent.ACTION_DOWN) {
				leadingGlassVelocityTracker?.addMovement(event)
				when(event.actionMasked) {
					MotionEvent.ACTION_MOVE -> {
						if(hypot(event.x-leadingGlassDownX, event.y-leadingGlassDownY)>touchSlop)
							leadingGlassMoved = true
						leadingPress.move(event.x - leadingGlassBounds.left, event.y - leadingGlassBounds.top)
						return true
					}
					MotionEvent.ACTION_UP -> {
						leadingGlassTouch = false
						leadingPress.release()
						removeCallbacks(markLeadingLongPress)
						leadingGlassVelocityTracker?.computeCurrentVelocity(1000)
						val upwardFling = isUpwardToolbarFling(leadingGlassVelocityTracker?.yVelocity ?: 0f, minimumFlingVelocity)
						leadingGlassVelocityTracker?.recycle()
						leadingGlassVelocityTracker = null
						if(showNewPostsState && leadingGlassBounds.contains(event.x, event.y))
							onNewPosts.run()
						else when(leadingGlassReleaseAction(leadingGlassLongPress, leadingGlassMoved, upwardFling)) {
							LeadingGlassReleaseAction.OPEN -> requestMenu(HomeToolbarMenuPage.TIMELINES)
							LeadingGlassReleaseAction.COLLAPSE -> closeMenu()
							LeadingGlassReleaseAction.KEEP_OPEN -> Unit
						}
						return true
					}
					MotionEvent.ACTION_CANCEL -> {
						leadingGlassTouch = false
						leadingPress.release()
						removeCallbacks(markLeadingLongPress)
						leadingGlassVelocityTracker?.recycle()
						leadingGlassVelocityTracker = null
						if(leadingGlassLongPress && !leadingGlassMoved)
							closeMenu()
						return true
					}
				}
			}
			if(!colorOs && !isMenuVisible()) {
				when(event.actionMasked) {
					MotionEvent.ACTION_DOWN -> if(leadingGlassBounds.contains(event.x, event.y)) {
						leadingGlassTouch = true
						leadingGlassLongPress = false
						leadingGlassMoved = false
						leadingGlassDownX = event.x
						leadingGlassDownY = event.y
						leadingPress.down(event.x - leadingGlassBounds.left, event.y - leadingGlassBounds.top)
						leadingGlassVelocityTracker?.recycle()
						leadingGlassVelocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
						removeCallbacks(markLeadingLongPress)
						postDelayed(markLeadingLongPress, ViewConfiguration.getLongPressTimeout().toLong())
						return true
					}
				}
			}
			if(style==LiquidGlassStyle.IOS && event.actionMasked==MotionEvent.ACTION_DOWN && isMenuVisible() && !isInsideActiveGlass(event.x, event.y)) {
				outsideGestureDown?.recycle()
				outsideGestureDown = MotionEvent.obtain(event)
				forwardingOutsideGesture = false
				closeMenu()
				return true
			}
			val down = outsideGestureDown
			if(down!=null) {
				if(!forwardingOutsideGesture && event.actionMasked==MotionEvent.ACTION_MOVE && hypot(event.x-down.x, event.y-down.y)>touchSlop) {
					forwardingOutsideGesture = true
					forwardToContent(down)
				}
				if(forwardingOutsideGesture)
					forwardToContent(event)
				if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL) {
					down.recycle()
					outsideGestureDown = null
					forwardingOutsideGesture = false
				}
				return true
			}
			return super.dispatchTouchEvent(event)
		}
	}.apply {
		addView(composeView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
	}

	/** Measured visible glass, in window coordinates, including open menus and layout transforms.
	 * The full-screen touch/capture host is not itself an occluding toolbar. */
	fun getVisibleBoundsInWindow(out: Rect): Boolean {
		out.setEmpty()
		if (!view.isAttachedToWindow || !view.isShown) return false
		glassCoordinates.forEach { coordinates ->
			if (coordinates != null && coordinates.isAttached) {
				val bounds = coordinates.boundsInWindow()
				if (!bounds.isEmpty) out.union(
					kotlin.math.floor(bounds.left).toInt(), kotlin.math.floor(bounds.top).toInt(),
					kotlin.math.ceil(bounds.right).toInt(), kotlin.math.ceil(bounds.bottom).toInt(),
				)
			}
		}
		return !out.isEmpty
	}

	fun setBackdropBitmap(bitmap: Bitmap?) {
		backdrop.update(bitmap)
	}
	fun setHardwareBackdrop(value: NativeGlassBackdrop?) { hardwareBackdropState = value }
	fun setContentScrolled(value: Boolean) { if (hyperOs) contentScrolledState = value }
	fun setContentScrollOffset(px: Int) { if (colorOs) scrollOffsetState = px.coerceAtLeast(0) }
	fun isHyperOsStyle(): Boolean = hyperOs
	fun isColorOsStyle(): Boolean = colorOs
	fun setContentTouchTarget(target: View?) { contentTouchTarget = target }
	fun setStatusBarInset(insetPx: Int) { statusBarInsetState = insetPx.coerceAtLeast(0) }
	fun setTimelines(items: List<HomeToolbarTimeline>, selectedIndex: Int) {
		timelinesState = items
		selectedTimelineState = if(style==LiquidGlassStyle.IOS) selectedIndex.coerceIn(0, (items.size-1).coerceAtLeast(0)) else selectedIndex
	}
	fun setShowNewPosts(show: Boolean) { showNewPostsState = show }
	fun setReminderState(hasUnreadAnnouncements: Boolean, hasUpdate: Boolean) {
		remindersState = homeToolbarReminderState(hasUnreadAnnouncements, hasUpdate)
	}
	fun setMenus(root: List<HomeToolbarMenuItem>, lists: List<HomeToolbarMenuItem>, hashtags: List<HomeToolbarMenuItem>) {
		rootMenuState = root
		listsState = lists
		hashtagsState = hashtags
	}
	fun setComposeMenu(items: List<HomeToolbarComposeMenuItem>) {
		composeMenuState = items
	}
	fun closeMenu() {
		val wasOpen = hasBackAction()
		val wasPending = pendingMenuPageState!=HomeToolbarMenuPage.NONE
		pendingMenuPageState = HomeToolbarMenuPage.NONE
		menuPageState = HomeToolbarMenuPage.NONE
		if(colorOs) colorOsBack.dismiss = null
		if(wasPending || (wasOpen && style!=LiquidGlassStyle.IOS)) menuOpenListener?.accept(false)
		if(wasOpen) backStateListener?.run()
	}
	private fun requestMenu(page: HomeToolbarMenuPage) {
		if(style!=LiquidGlassStyle.IOS) {
			val wasOpen = hasBackAction()
			menuPageState = page
			if(!wasOpen) {
				menuOpenListener?.accept(true)
				backStateListener?.run()
			}
			return
		}
		if(menuPageState!=HomeToolbarMenuPage.NONE) {
			menuPageState = page
			return
		}
		if(pendingMenuPageState==page) return
		pendingMenuPageState = page
		menuOpenListener?.accept(true)
		backStateListener?.run()
		view.postOnAnimation {
			if(pendingMenuPageState==page) {
				menuPageState = page
				pendingMenuPageState = HomeToolbarMenuPage.NONE
			}
		}
	}
	private fun forwardToContent(source: MotionEvent) {
		val target = contentTouchTarget ?: return
		val event = MotionEvent.obtain(source)
		val hostLocation = IntArray(2)
		val targetLocation = IntArray(2)
		view.getLocationOnScreen(hostLocation)
		target.getLocationOnScreen(targetLocation)
		event.offsetLocation((hostLocation[0]-targetLocation[0]).toFloat(), (hostLocation[1]-targetLocation[1]).toFloat())
		target.dispatchTouchEvent(event)
		event.recycle()
	}
	private fun isMenuVisible(): Boolean = menuPageState!=HomeToolbarMenuPage.NONE || pendingMenuPageState!=HomeToolbarMenuPage.NONE

	private fun isInsideActiveGlass(x: Float, y: Float): Boolean {
		val density = view.resources.displayMetrics.density
		val activePage = menuPageState.takeIf { it!=HomeToolbarMenuPage.NONE } ?: pendingMenuPageState
		val top = statusBarInsetState + ToolbarMenuGeometry.TOP_OFFSET_DP * density
		val rowCount = when(activePage) {
			HomeToolbarMenuPage.TIMELINES -> timelinesState.size
			HomeToolbarMenuPage.COMPOSE -> composeMenuState.size
			HomeToolbarMenuPage.ROOT -> rootMenuState.size
			HomeToolbarMenuPage.LISTS -> listsState.size + 1
			HomeToolbarMenuPage.HASHTAGS -> hashtagsState.size + 1
			HomeToolbarMenuPage.NONE -> 0
		}
		if(y !in top..(top + ToolbarMenuGeometry.heightDp(rowCount) * density)) return false
		val fromStart = if(toolbarLayoutDirection==LayoutDirection.Rtl) view.width - x else x
		val fromEnd = view.width - fromStart
		return when(activePage) {
			HomeToolbarMenuPage.TIMELINES -> fromStart in TOOLBAR_EDGE_DP*density..(TOOLBAR_EDGE_DP + TOOLBAR_MENU_WIDTH_DP)*density
			HomeToolbarMenuPage.COMPOSE -> fromEnd in TOOLBAR_EDGE_DP*density..(TOOLBAR_EDGE_DP + COMPOSE_MENU_WIDTH_DP)*density
			HomeToolbarMenuPage.ROOT, HomeToolbarMenuPage.LISTS, HomeToolbarMenuPage.HASHTAGS -> fromEnd in TOOLBAR_EDGE_DP*density..(TOOLBAR_EDGE_DP + TOOLBAR_MENU_WIDTH_DP)*density
			HomeToolbarMenuPage.NONE -> false
		}
	}

	private fun activateComposeItem(index: Int) {
		composeMenuState.getOrNull(index)?.let { item ->
			closeMenu()
			onMenuItem.accept(item.id)
		}
	}
	private fun activateMenuItem(page: HomeToolbarMenuPage, item: HomeToolbarMenuItem) {
		when(item.id) {
			R.id.lists -> menuPageState = HomeToolbarMenuPage.LISTS
			R.id.hashtags -> menuPageState = HomeToolbarMenuPage.HASHTAGS
			else -> {
				closeMenu()
				if(page==HomeToolbarMenuPage.TIMELINES) onTimelineSelected.accept(item.id) else onMenuItem.accept(item.id)
			}
		}
	}
	fun setMenuOpenListener(listener: Consumer<Boolean>?) { menuOpenListener = listener }
	fun setBackStateListener(listener: Runnable?) { backStateListener = listener }
	fun hasBackAction(): Boolean = shouldConsumeToolbarBack(menuPageState!=HomeToolbarMenuPage.NONE, pendingMenuPageState!=HomeToolbarMenuPage.NONE)
	fun onBackPressed(): Boolean {
		if(!hasBackAction()) return false
		if(colorOs && colorOsBack.handle()) return true
		closeMenu()
		return true
	}
	fun dispose() {
		backStateListener = null
		menuOpenListener = null
		pendingMenuPageState = HomeToolbarMenuPage.NONE
		menuPageState = HomeToolbarMenuPage.NONE
		if(colorOs) colorOsBack.dismiss = null
		view.removeCallbacks(markLeadingLongPress)
		leadingGlassVelocityTracker?.recycle()
		leadingGlassVelocityTracker = null
		outsideGestureDown?.recycle()
		outsideGestureDown = null
		contentTouchTarget = null
		glassCoordinates.fill(null)
		hardwareBackdropState = null
		composeView.disposeComposition()
	}

	@Composable
	private fun ToolbarContent() {
		val visualSpec = homeLiquidToolbarVisualSpec()
		val motionSpec = homeLiquidToolbarMotionSpec()
		val contentColor = MiuixTheme.colorScheme.onSurface
		val density = LocalDensity.current
		val textMeasurer = rememberTextMeasurer()
		val topInset = with(density) { statusBarInsetState.toDp() }
		val currentTimeline = timelinesState.getOrNull(selectedTimelineState)
		val showChevron = !showNewPostsState
		val leadingTitle = if(showChevron) currentTimeline?.title.orEmpty() else stringResource(R.string.see_new_posts)
		val leadingStyle = MiuixTheme.textStyles.main.copy(fontSize = visualSpec.titleTextSp.sp, fontWeight = FontWeight.Medium)
		val titleWidthPx = textMeasurer.measure(
			text = leadingTitle,
			style = leadingStyle,
			maxLines = 1,
			softWrap = false,
		).size.width
		val direction = LocalLayoutDirection.current
		SideEffect { toolbarLayoutDirection = direction }
		val actionSize = TOOLBAR_ACTION_SIZE_DP.dp
		val edge = TOOLBAR_EDGE_DP.dp
		val toolbarTop = topInset + ToolbarMenuGeometry.TOP_OFFSET_DP.dp
		val composeLabel = stringResource(R.string.new_post)
		val moreLabel = stringResource(R.string.more_options)
		val menuItems = when(menuPageState) {
			HomeToolbarMenuPage.TIMELINES -> timelinesState.map { HomeToolbarMenuItem(it.id, it.title, it.iconRes) }
			HomeToolbarMenuPage.COMPOSE -> composeMenuState.map { HomeToolbarMenuItem(it.id, it.title, 0) }
			HomeToolbarMenuPage.LISTS -> listsState
			HomeToolbarMenuPage.HASHTAGS -> hashtagsState
			HomeToolbarMenuPage.ROOT -> rootMenuState
			HomeToolbarMenuPage.NONE -> emptyList()
		}
		val menuVisible = isMenuVisible()
		val menuAnimSpec = homeLiquidToolbarMenuAnimationSpec()
		val scrimAlpha by animateFloatAsState(
			targetValue = if(menuVisible) 0.30f else 0f,
			animationSpec = androidx.compose.animation.core.tween(
				durationMillis = if(menuVisible) menuAnimSpec.dimEnterDurationMs else menuAnimSpec.dimExitDurationMs,
				easing = top.yukonga.miuix.kmp.anim.SinOutEasing,
			),
			label = "toolbarMenuScrim",
		)
		BoxWithConstraints(
			modifier = Modifier
				.fillMaxSize()
				.onGloballyPositioned { backdrop.updateOriginInWindow(it.positionInWindow()) },
		) {
			// Match Compose's per-child pixel rounding, and use the real split-window width.
			val roundDp: (Int) -> Int = { with(density) { it.dp.roundToPx() } }
			val maxLeadingPx = homeToolbarLeadingMaxWidthPx(constraints.maxWidth, roundDp)
			val targetLeadingPx = homeToolbarCollapsedWidthPx(titleWidthPx, showChevron, maxLeadingPx, roundDp)
			val leadingMaxWidth = with(density) { maxLeadingPx.toDp() }
			val leadingTargetWidth = with(density) { targetLeadingPx.toDp() }
			val animatedLeadingWidth by androidx.compose.animation.core.animateDpAsState(
				targetValue = leadingTargetWidth,
				animationSpec = spring(dampingRatio = motionSpec.dampingRatio, stiffness = motionSpec.stiffness),
				label = "leadingToolbarWidth",
			)
			// A new, longer title should not be ellipsized while the old width catches up.
			val leadingClosedWidth = animatedLeadingWidth.coerceIn(leadingTargetWidth, leadingMaxWidth)
			Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrimAlpha)))
			val leadingExpanded = menuPageState==HomeToolbarMenuPage.TIMELINES
			MorphingGlassContainer(
				expanded = leadingExpanded,
				closedWidth = leadingClosedWidth,
				closedHeight = actionSize,
				expandedWidth = TOOLBAR_MENU_WIDTH_DP.dp,
				minClosedContentWidth = leadingTargetWidth,
				expandedHeight = ToolbarMenuGeometry.heightDp(timelinesState.size).dp,
				backdrop = backdrop,
				anchorFractionX = if(direction==LayoutDirection.Ltr) 0f else 1f,
				selectionItemCount = menuItems.size,
				enableDragSelection = shouldInstallToolbarDragRecognizer(isLeading = true),
				shouldExpandFromClosed = { _, _ -> false },
				onExpansionRequested = { requestMenu(HomeToolbarMenuPage.TIMELINES) },
				onClosedTap = { _, _ -> },
				modifier = Modifier.zIndex(toolbarGlassZIndex(leadingExpanded)).align(Alignment.TopStart)
					.padding(top = toolbarTop, start = edge).testTag("home-liquid-leading"),
				onExpansionStarted = {},
				onExpansionFinished = { open -> if(!open && menuPageState==HomeToolbarMenuPage.NONE) menuOpenListener?.accept(false) },
				onClick = { if(showNewPostsState) onNewPosts.run() else requestMenu(HomeToolbarMenuPage.TIMELINES) },
				onSelectionChanged = { highlightedMenuIndexState = it },
				onSelectionConfirmed = { index -> menuItems.getOrNull(index)?.let { activateMenuItem(HomeToolbarMenuPage.TIMELINES, it) } },
				onUpwardFling = { closeMenu() },
				onBoundsChanged = { position, size -> leadingGlassBounds.set(position.x, position.y, position.x + size.width, position.y + size.height) },
				onLayoutCoordinates = { glassCoordinates[0] = it },
				pressInput = leadingPress,
				closedContent = {
					Row(Modifier.height(actionSize).padding(horizontal = edge), verticalAlignment = Alignment.CenterVertically) {
						ResourceIcon(if(showChevron) currentTimeline?.iconRes ?: R.drawable.ic_fluent_home_24_regular else R.drawable.ic_fluent_arrow_up_16_filled, TOOLBAR_LEADING_ICON_DP, contentColor)
						Spacer(Modifier.width(TOOLBAR_TITLE_GAP_DP.dp))
						Text(
							text = leadingTitle,
							modifier = Modifier.weight(1f, fill = false).testTag("home-liquid-leading-title"),
							style = leadingStyle,
							maxLines = 1,
							softWrap = false,
							overflow = TextOverflow.Ellipsis,
						)
						if(showChevron) {
							Spacer(Modifier.width(TOOLBAR_CHEVRON_GAP_DP.dp))
							ResourceIcon(R.drawable.ic_fluent_chevron_down_16_filled, TOOLBAR_CHEVRON_DP, contentColor)
						}
					}
				},
				expandedContent = {
					MenuContent(page = HomeToolbarMenuPage.TIMELINES, highlightedIndex = highlightedMenuIndexState)
				},
			)

			val trailingExpanded = menuPageState==HomeToolbarMenuPage.ROOT || menuPageState==HomeToolbarMenuPage.LISTS || menuPageState==HomeToolbarMenuPage.HASHTAGS
			val trailingRows = if(menuPageState==HomeToolbarMenuPage.COMPOSE) composeMenuState.size else menuItems.size + if(menuPageState==HomeToolbarMenuPage.LISTS || menuPageState==HomeToolbarMenuPage.HASHTAGS) 1 else 0
			val trailingHasBack = menuPageState==HomeToolbarMenuPage.LISTS || menuPageState==HomeToolbarMenuPage.HASHTAGS
			MorphingGlassContainer(
				expanded = trailingExpanded,
				closedWidth = actionSize,
				closedHeight = actionSize,
				expandedWidth = TOOLBAR_MENU_WIDTH_DP.dp,
				expandedHeight = ToolbarMenuGeometry.heightDp(trailingRows).dp,
				backdrop = backdrop,
				anchorFractionX = if(direction==LayoutDirection.Ltr) 1f else 0f,
				selectionItemCount = trailingRows,
				enableDragSelection = shouldInstallToolbarDragRecognizer(isLeading = false),
				shouldExpandFromClosed = { _, _ -> true },
				onExpansionRequested = { requestMenu(HomeToolbarMenuPage.ROOT) },
				onClosedTap = { _, _ -> requestMenu(HomeToolbarMenuPage.ROOT) },
				modifier = Modifier.zIndex(toolbarGlassZIndex(trailingExpanded)).align(Alignment.TopEnd)
					.padding(top = toolbarTop, end = edge).semantics { if(!trailingExpanded) contentDescription = moreLabel },
				onExpansionStarted = {},
				onExpansionFinished = { open -> if(!open && menuPageState==HomeToolbarMenuPage.NONE) menuOpenListener?.accept(false) },
				onClick = { if(!trailingExpanded) requestMenu(HomeToolbarMenuPage.ROOT) },
				onSelectionChanged = { highlightedMenuIndexState = it },
				onSelectionConfirmed = { rawIndex ->
					val hasBack = trailingHasBack
					if(hasBack && rawIndex==0) menuPageState = HomeToolbarMenuPage.ROOT
					else menuItems.getOrNull(rawIndex - if(hasBack) 1 else 0)?.let { activateMenuItem(menuPageState, it) }
				},
				onUpwardFling = { closeMenu() },
				onBoundsChanged = { _, _ -> },
				onLayoutCoordinates = { glassCoordinates[1] = it },
				closedContent = {
					Box {
						ToolbarIcon(R.drawable.ic_fluent_more_vertical_24_regular)
						if(remindersState.overflowBadged) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(Color.Red, CircleShape))
					}
				},
				expandedContent = { MenuContent(menuPageState, highlightedMenuIndexState) },
			)

			// The same bias positions the closed button and anchors the morph on its press point.
			val composeExpanded = menuPageState==HomeToolbarMenuPage.COMPOSE || pendingMenuPageState==HomeToolbarMenuPage.COMPOSE
			val composeMenuRows = composeMenuState.size
			val composeAnchor = (1f + (if(direction==LayoutDirection.Ltr) COMPOSE_ALIGNMENT_BIAS else -COMPOSE_ALIGNMENT_BIAS)) / 2f
			Box(
				Modifier
					.zIndex(toolbarGlassZIndex(composeExpanded))
					.align(Alignment.TopEnd)
					.padding(top = toolbarTop, end = edge)
					.width(COMPOSE_MENU_WIDTH_DP.dp)
			) {
				MorphingGlassContainer(
					expanded = composeExpanded,
					closedWidth = actionSize,
					closedHeight = actionSize,
					expandedWidth = COMPOSE_MENU_WIDTH_DP.dp,
					expandedHeight = ToolbarMenuGeometry.heightDp(composeMenuRows).dp,
					backdrop = backdrop,
					anchorFractionX = composeAnchor,
					selectionItemCount = composeMenuRows,
					enableDragSelection = shouldInstallToolbarDragRecognizer(isLeading = false),
					shouldExpandFromClosed = { _, _ -> true },
					onExpansionRequested = { requestMenu(HomeToolbarMenuPage.COMPOSE) },
					onClosedTap = { _, _ -> requestMenu(HomeToolbarMenuPage.COMPOSE) },
					modifier = Modifier.align(BiasAlignment(horizontalBias = COMPOSE_ALIGNMENT_BIAS, verticalBias = -1f))
						.semantics { if(!composeExpanded) contentDescription = composeLabel },
					onExpansionStarted = {},
					onExpansionFinished = { open -> if(!open && menuPageState==HomeToolbarMenuPage.NONE) menuOpenListener?.accept(false) },
					onClick = { if(!composeExpanded) requestMenu(HomeToolbarMenuPage.COMPOSE) },
					onSelectionChanged = { highlightedMenuIndexState = it },
					onSelectionConfirmed = { index -> activateComposeItem(index) },
					onUpwardFling = { closeMenu() },
					onBoundsChanged = { _, _ -> },
					onLayoutCoordinates = { glassCoordinates[2] = it },
					closedContent = {
						Box(Modifier.size(actionSize), contentAlignment = Alignment.Center) {
							ResourceIcon(R.drawable.ic_fluent_edit_24_regular, 24, contentColor)
						}
					},
					expandedContent = {
						MenuContent(HomeToolbarMenuPage.COMPOSE, highlightedMenuIndexState)
					},
				)
			}
		}
	}

	@Composable
	private fun HardwareToolbarContent() {
		val currentTimeline = timelinesState.firstOrNull { it.id == selectedTimelineState } ?: timelinesState.firstOrNull()
		val timelineEntries = remember(timelinesState, currentTimeline?.id) {
			listOf(DropdownEntry(items = timelinesState.map { item ->
				DropdownItem(text = item.title, selected = item.id == currentTimeline?.id, icon = menuIcon(item.iconRes), onClick = { closeMenu(); onTimelineSelected.accept(item.id) })
			}))
		}
		val composeEntries = remember(composeMenuState) {
			listOf(DropdownEntry(items = composeMenuState.map { item ->
				DropdownItem(text = item.title, icon = item.iconRes?.let { menuIcon(it) } ?: { modifier ->
					Icon(imageVector = item.icon, contentDescription = null, modifier = modifier, tint = MiuixTheme.colorScheme.onSurface)
				}, onClick = { closeMenu(); onMenuItem.accept(item.id) })
			}))
		}
		val moreEntries = remember(rootMenuState, listsState, hashtagsState, remindersState) {
			listOf(DropdownEntry(items = rootMenuState.map { item ->
				val children = when (item.id) { R.id.lists -> listsState; R.id.hashtags -> hashtagsState; else -> emptyList() }
				DropdownItem(
					text = item.title,
					icon = menuIcon(item.iconRes, (item.id == R.id.announcements && remindersState.announcementsBadged) ||
						(item.id == R.id.settings && remindersState.settingsBadged)),
					children = children.takeIf { it.isNotEmpty() }?.map { child ->
						DropdownItem(text = child.title, icon = menuIcon(child.iconRes), onClick = { closeMenu(); onMenuItem.accept(child.id) })
					},
					onClick = { closeMenu(); onMenuItem.accept(item.id) },
				)
			}))
		}
		if (colorOs) {
			ColorOsHomeToolbar(hardwareBackdropState?.colorOs, scrollOffsetState.toFloat(), statusBarInsetState,
				currentTimeline, showNewPostsState, remindersState.overflowBadged, menuPageState,
				timelineEntries, composeEntries, moreEntries, ::requestMenu, { onNewPosts.run() }, ::closeMenu,
				{ index, coordinates -> glassCoordinates[index] = coordinates }, colorOsBack)
			return
		}
		val leading = rememberGlassPopupAnchor()
		val more = rememberGlassPopupAnchor()
		val compose = rememberGlassPopupAnchor()
		val tint = MiuixTheme.colorScheme.onSurface
		val showChevron = !showNewPostsState
		val title = if (showChevron) currentTimeline?.title.orEmpty() else stringResource(R.string.see_new_posts)
		val titleStyle = MiuixTheme.textStyles.main.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium)
		val density = LocalDensity.current
		val topInset = with(density) { statusBarInsetState.toDp() }
		val direction = LocalLayoutDirection.current
		SideEffect { toolbarLayoutDirection = direction }
		val source = hardwareBackdropState?.takeIf { it.ready }
		BoxWithConstraints(Modifier.fillMaxSize()) {
			val textMeasurer = rememberTextMeasurer()
			val titleWidth = remember(title, titleStyle, textMeasurer) {
				textMeasurer.measure(title, style = titleStyle, maxLines = 1, softWrap = false).size.width
			}
			val leadingWidth = with(density) {
				val max = (constraints.maxWidth - 2 * (HyperOsHeaderEdge.roundToPx() + HyperOsHeaderButtonSize.roundToPx() + HyperOsActionSpacing.roundToPx())).coerceAtLeast(1)
				val fixed = 2 * HyperOsHeaderEdge.roundToPx() + 28.dp.roundToPx() + TOOLBAR_TITLE_GAP_DP.dp.roundToPx() +
					if (showChevron) TOOLBAR_CHEVRON_DP.dp.roundToPx() + TOOLBAR_CHEVRON_GAP_DP.dp.roundToPx() else 0
				(titleWidth + fixed).coerceAtLeast(96.dp.roundToPx()).coerceAtMost(max).toDp()
			}
			val moreLabel = stringResource(R.string.more_options)
			val composeLabel = stringResource(R.string.new_post)
			val active = menuPageState
			val leadingContents: @Composable () -> Unit = {
				Row(Modifier.width(leadingWidth).height(HyperOsHeaderButtonSize).padding(horizontal = HyperOsHeaderEdge), verticalAlignment = Alignment.CenterVertically) {
					ResourceIcon(if (showChevron) currentTimeline?.iconRes ?: R.drawable.ic_fluent_home_24_regular else R.drawable.ic_fluent_arrow_up_16_filled, 28, tint)
					Spacer(Modifier.width(TOOLBAR_TITLE_GAP_DP.dp))
					Text(title, Modifier.weight(1f, fill = false).testTag("home-liquid-leading-title"), style = titleStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
					if (showChevron) {
						Spacer(Modifier.width(TOOLBAR_CHEVRON_GAP_DP.dp))
						ResourceIcon(R.drawable.ic_fluent_chevron_down_16_filled, TOOLBAR_CHEVRON_DP, tint)
					}
				}
			}
			val moreContents: @Composable () -> Unit = {
				Box {
					ResourceIcon(R.drawable.ic_fluent_more_vertical_24_regular, 28, tint)
					if (remindersState.overflowBadged) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(Color.Red, CircleShape))
				}
			}
			val composeContents: @Composable () -> Unit = { ResourceIcon(R.drawable.ic_fluent_edit_24_regular, 28, tint) }
			val top = topInset + (HyperOsHeaderHeight - HyperOsHeaderButtonSize) / 2
			HyperOsHeader(source, contentScrolledState, topInset, controls = {
				GlassIconButton(
					onClick = { if (showNewPostsState) onNewPosts.run() else requestMenu(HomeToolbarMenuPage.TIMELINES) },
					modifier = Modifier.align(Alignment.TopStart).padding(start = HyperOsHeaderEdge, top = top)
						.testTag("home-liquid-leading").glassPopupAnchor(leading, HyperOsHeaderButtonSize / 2, floating = true)
						.onGloballyPositioned {
							glassCoordinates[0] = it
							val bounds = it.boundsInWindow()
							view.getLocationInWindow(leadingWindowOrigin)
							val (x, y) = leadingWindowOrigin
							leadingGlassBounds.set(bounds.left-x, bounds.top-y, bounds.right-x, bounds.bottom-y)
						},
					width = leadingWidth,
				) { Box(Modifier.glassPopupAnchorContent(leading)) { leadingContents() } }
				Row(Modifier.align(Alignment.TopEnd).padding(top = top, end = HyperOsHeaderEdge), verticalAlignment = Alignment.CenterVertically) {
					GlassIconButton(
						onClick = { requestMenu(HomeToolbarMenuPage.COMPOSE) },
						modifier = Modifier.onGloballyPositioned { glassCoordinates[2] = it }
							.semantics { contentDescription = composeLabel }.glassPopupAnchor(compose, HyperOsHeaderButtonSize / 2, floating = true),
					) { Box(Modifier.glassPopupAnchorContent(compose)) { composeContents() } }
					Spacer(Modifier.width(HyperOsActionSpacing))
					GlassIconButton(
						onClick = { requestMenu(HomeToolbarMenuPage.ROOT) },
						modifier = Modifier.onGloballyPositioned { glassCoordinates[1] = it }
							.semantics { contentDescription = moreLabel }.glassPopupAnchor(more, HyperOsHeaderButtonSize / 2, floating = true),
					) { Box(Modifier.glassPopupAnchorContent(more)) { moreContents() } }
				}
			}, popups = { scene ->
				// Unlike the iOS morph, a floating popup does not change the timeline's top padding.
				GlassIconDropdownMenu(active == HomeToolbarMenuPage.TIMELINES, ::closeMenu, leading, leadingContents,
					timelineEntries, scene, horizontalAlignment = Alignment.Start, handleBack = false)
				GlassIconDropdownMenu(active == HomeToolbarMenuPage.COMPOSE, ::closeMenu, compose, composeContents, composeEntries, scene, handleBack = false)
				GlassIconDropdownMenu(active == HomeToolbarMenuPage.ROOT, ::closeMenu, more, moreContents, moreEntries, scene,
					collapseOnSelection = false, handleBack = false)
			})
		}
	}

	private fun menuIcon(@DrawableRes icon: Int, badged: Boolean = false): @Composable (Modifier) -> Unit = { modifier ->
		Box(modifier) {
			ResourceIcon(icon, 24, MiuixTheme.colorScheme.onSurface)
			if (badged) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(Color.Red, CircleShape))
		}
	}

	@Composable
	private fun MenuContent(page: HomeToolbarMenuPage, highlightedIndex: Int?) {
		if(page==HomeToolbarMenuPage.TIMELINES || page==HomeToolbarMenuPage.ROOT || page==HomeToolbarMenuPage.COMPOSE) {
			MenuPage(page, highlightedIndex)
			return
		}
		AnimatedContent(
			targetState = page,
			transitionSpec = {
				val forward = targetState==HomeToolbarMenuPage.LISTS || targetState==HomeToolbarMenuPage.HASHTAGS
				(slideInHorizontally(
					animationSpec = spring(dampingRatio = 0.86f, stiffness = 560f),
					initialOffsetX = { if(forward) 18 else -18 },
				) + fadeIn()).togetherWith(
					slideOutHorizontally(
						animationSpec = spring(dampingRatio = 0.9f, stiffness = 620f),
						targetOffsetX = { if(forward) -18 else 18 },
					) + fadeOut(),
				).using(SizeTransform(clip = false))
			},
			label = "toolbarMenuPage",
		) { animatedPage -> MenuPage(animatedPage, highlightedIndex) }
	}

	@Composable
	private fun MenuPage(animatedPage: HomeToolbarMenuPage, highlightedIndex: Int?) {
		val offset = if(animatedPage==HomeToolbarMenuPage.LISTS || animatedPage==HomeToolbarMenuPage.HASHTAGS) 1 else 0
		Column(
			Modifier
				.heightIn(max = ToolbarMenuGeometry.MAX_HEIGHT_DP.dp)
				.verticalScroll(rememberScrollState())
				.padding(top = ToolbarMenuGeometry.CONTENT_TOP_PADDING_DP.dp, bottom = ToolbarMenuGeometry.CONTENT_BOTTOM_PADDING_DP.dp),
		) {
				if(animatedPage==HomeToolbarMenuPage.COMPOSE) {
					composeMenuState.forEachIndexed { index, item ->
						if(item.iconRes!=null) {
							MenuRow(item.iconRes, item.title, false, highlightedIndex==index+offset) { activateComposeItem(index) }
						} else {
							MenuRow(item.icon, item.title, false, highlightedIndex==index+offset) { activateComposeItem(index) }
						}
					}
					return@Column
				}
				if(animatedPage==HomeToolbarMenuPage.LISTS || animatedPage==HomeToolbarMenuPage.HASHTAGS) {
					MenuRow(R.drawable.ic_fluent_chevron_left_24_regular, view.context.getString(R.string.back), false, highlightedIndex==0) { menuPageState = HomeToolbarMenuPage.ROOT }
}
			val animatedItems = when(animatedPage) {
					HomeToolbarMenuPage.TIMELINES -> timelinesState.map { HomeToolbarMenuItem(it.id, it.title, it.iconRes) }
					HomeToolbarMenuPage.LISTS -> listsState
					HomeToolbarMenuPage.HASHTAGS -> hashtagsState
					HomeToolbarMenuPage.ROOT -> rootMenuState
					HomeToolbarMenuPage.COMPOSE -> emptyList()
					HomeToolbarMenuPage.NONE -> emptyList()
				}
				animatedItems.forEachIndexed { index, item ->
					val badged = (item.id==R.id.announcements && remindersState.announcementsBadged) || (item.id==R.id.settings && remindersState.settingsBadged)
					MenuRow(item.iconRes, item.title, badged, highlightedIndex==index+offset) { activateMenuItem(animatedPage, item) }
				}
			}
	}

	@Composable
	private fun MenuRow(@DrawableRes icon: Int, title: String, badged: Boolean, highlighted: Boolean, onClick: () -> Unit) {
		Row(
			modifier = Modifier.fillMaxWidth().height(ToolbarMenuGeometry.ROW_HEIGHT_DP.dp).clip(RoundedCornerShape(14.dp)).background(if(highlighted) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			ResourceIcon(icon, 24, MiuixTheme.colorScheme.onSurface)
			Spacer(Modifier.width(12.dp))
			Text(title, modifier = Modifier.weight(1f), fontSize = homeLiquidToolbarVisualSpec().menuTextSp.sp)
			if(badged) Box(Modifier.size(7.dp).background(Color.Red, CircleShape))
		}
	}

	@Composable
	private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, badged: Boolean, highlighted: Boolean, onClick: () -> Unit) {
		Row(
			modifier = Modifier.fillMaxWidth().height(ToolbarMenuGeometry.ROW_HEIGHT_DP.dp).clip(RoundedCornerShape(14.dp)).background(if(highlighted) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(imageVector = icon, contentDescription = null, tint = MiuixTheme.colorScheme.onSurface)
			Spacer(Modifier.width(12.dp))
			Text(title, modifier = Modifier.weight(1f), fontSize = homeLiquidToolbarVisualSpec().menuTextSp.sp)
			if(badged) Box(Modifier.size(7.dp).background(Color.Red, CircleShape))
		}
	}


	@Composable
	private fun GlassSurface(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
		val isDark = isInDarkTheme()
		val interactionSource = remember { MutableInteractionSource() }
		val pressed by interactionSource.collectIsPressedAsState()
		val motionSpec = homeLiquidToolbarMotionSpec()
			val outlineHighlight = rememberIsolatedGlassHighlight(iosIndicatorSpecular, extraDegrees = -45f)
		val scale by animateFloatAsState(
			targetValue = if(pressed) 0.96f else 1f,
			animationSpec = spring(motionSpec.dampingRatio, motionSpec.stiffness),
			label = "glassPressScale",
		)
		val surfaceAlpha = homeLiquidToolbarVisualSpec().surfaceAlpha
		val surface = if(isDark) Color.Black.copy(alpha = surfaceAlpha) else Color.White.copy(alpha = surfaceAlpha)
		Row(
			modifier = modifier
				.graphicsLayer { scaleX = scale; scaleY = scale }
				.then(
					if(isRuntimeShaderSupported()) Modifier.drawBackdrop(
						backdrop = backdrop,
						shape = { RoundedCornerShape(24.dp) },
						effects = { vibrancy(); blur(homeLiquidToolbarVisualSpec().blurRadiusDp.dp.toPx(), homeLiquidToolbarVisualSpec().blurRadiusDp.dp.toPx()); lens(12.dp.toPx(), 16.dp.toPx()) },
						highlight = { outlineHighlight.value.copy(alpha = 0.75f) },
						onDrawSurface = { drawRect(surface) },
					) else Modifier.background(surface, RoundedCornerShape(24.dp)),
				)
				.clip(RoundedCornerShape(24.dp))
				.clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
				.padding(horizontal = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			content = { content() },
		)
	}

	@Composable
	private fun ToolbarIcon(@DrawableRes icon: Int) {
		Box(Modifier.size(48.dp).padding(12.dp)) {
			ResourceIcon(icon, 24, MiuixTheme.colorScheme.onSurface)
		}
	}

	@Composable
	private fun ResourceIcon(@DrawableRes icon: Int, sizeDp: Int, tint: Color) {
		AndroidView(
			modifier = Modifier.size(sizeDp.dp),
			factory = { context -> ImageView(context).apply {
				scaleType = ImageView.ScaleType.CENTER_INSIDE
				isClickable = false
				isFocusable = false
				isEnabled = false
			} },
			update = { imageView ->
				imageView.setImageResource(icon)
				imageView.imageTintList = ColorStateList.valueOf(tint.toArgb())
			},
		)
	}
}

/** Inflate the original Fluent vectors with Android's theme so their path alpha survives tinting. */
@Composable
internal fun HomeToolbarResourceIcon(@DrawableRes icon: Int, size: Dp, tint: Color, fitCenter: Boolean = false) {
	AndroidView(
		modifier = Modifier.size(size),
		factory = { context -> ImageView(context).apply {
			isClickable = false
			isFocusable = false
			isEnabled = false
			importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
		} },
		update = { imageView ->
			imageView.scaleType = if (fitCenter) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_INSIDE
			imageView.setImageResource(icon)
			val color = tint.toArgb()
			if (imageView.imageTintList?.defaultColor != color) imageView.imageTintList = ColorStateList.valueOf(color)
		},
	)
}
