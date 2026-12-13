package org.joinmastodon.android.ui.compose.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PorterDuff
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import java.util.function.IntConsumer
import java.util.function.IntPredicate
import me.grishka.appkit.imageloader.ViewImageLoader
import me.grishka.appkit.imageloader.requests.UrlImageLoaderRequest
import me.grishka.appkit.utils.V
import org.joinmastodon.android.GlobalUserPreferences.LiquidGlassStyle
import org.joinmastodon.android.R
import org.joinmastodon.android.ui.compose.ui.isInDarkTheme
import org.joinmastodon.android.ui.glass.coloros.ColorOsFloatingNavigation
import org.joinmastodon.android.ui.glass.coloros.ColorOsNavigationItem
import org.joinmastodon.android.ui.glass.coloros.shader.ProvideColorOsShaderCache
import org.joinmastodon.android.ui.OutlineProviders
import org.joinmastodon.android.ui.views.ItshoverNavigationIconView
import org.joinmastodon.android.ui.compose.AppState
import org.joinmastodon.android.ui.compose.LocalAppState
import org.joinmastodon.android.ui.compose.MiuixAppTheme
import org.joinmastodon.android.ui.compose.navigation.liquid.IosLiquidGlassNavigationBar
import org.joinmastodon.android.ui.glass.hyperos.HyperOsGlassTheme
import org.joinmastodon.android.ui.glass.hyperos.NativeGlassBackdrop
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassNavigationBar
import org.joinmastodon.android.ui.glass.hyperos.glass.glassNavigationBottomPadding
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

object HomeNavigationTabs {
	@JvmField
	val ids = intArrayOf(
		R.id.tab_home,
		R.id.tab_messages,
		R.id.tab_map,
		R.id.tab_diaper,
		R.id.tab_profile,
	)

	@JvmStatic
	fun indexOf(tabId: Int): Int = when (tabId) {
		R.id.tab_search -> ids.indexOf(R.id.tab_messages)
		R.id.tab_friend_request -> ids.indexOf(R.id.tab_home)
		else -> ids.indexOf(tabId).takeIf { it >= 0 } ?: 0
	}
}

internal fun snapNavigationDragTarget(value: Float, tabsCount: Int): Int =
	value.roundToInt().coerceIn(0, tabsCount - 1)

class HomeLiquidNavigationController @JvmOverloads constructor(
	context: Context,
	initialSelectedTab: Int,
	private val avatarUrl: String?,
	private val onTabClick: IntConsumer,
	private val onTabLongClick: IntPredicate,
	private val style: LiquidGlassStyle = LiquidGlassStyle.IOS,
) {
	private val hyperOs = style == LiquidGlassStyle.HYPEROS
	private var selectedTabState by mutableIntStateOf(initialSelectedTab)
	private var unreadBadgeState by mutableStateOf<String?>(null)
	private var diaperBadgeVisibleState by mutableStateOf(false)
	private var bottomInsetState by mutableIntStateOf(0)
	private var mapBackdropActive by mutableStateOf(false)
	private var mapSourceState by mutableStateOf<View?>(null)
	private var fillAlphaState by mutableStateOf(-1f)
	private val backdrop = ViewBitmapBackdrop()
	private val mapBackdrop = MapNavigationBackdrop()
	private var hardwareBackdropState by mutableStateOf<NativeGlassBackdrop?>(null)
	internal val currentBackdrop: top.yukonga.miuix.kmp.blur.Backdrop
		get() = if (mapBackdropActive) mapBackdrop else backdrop

	val view = ComposeView(context).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
		setContent {
			CompositionLocalProvider(LocalAppState provides AppState()) {
				if (hyperOs) HyperOsGlassTheme { HomeLiquidNavigationContent() }
				else MiuixAppTheme { HomeLiquidNavigationContent() }
			}
		}
	}

	fun setSelectedTab(tabId: Int) {
		selectedTabState = tabId
	}

	fun setUnreadBadge(text: String?) {
		unreadBadgeState = text
	}

	fun setDiaperBadgeVisible(visible: Boolean) {
		diaperBadgeVisibleState = visible
	}

	fun setBottomInset(insetPx: Int) {
		bottomInsetState = insetPx.coerceAtLeast(0)
	}

	fun setBackdropBitmap(bitmap: Bitmap?) {
		if (!mapBackdropActive) backdrop.update(bitmap)
	}

	fun setHardwareBackdrop(value: NativeGlassBackdrop?) { hardwareBackdropState = value }

	/** Enter map mode even during LOADING: a normal strip must never replace a map sample. */
	fun setMapBackdropActive(active: Boolean, fillAlpha: Float) {
		if (mapBackdropActive != active) {
			mapBackdrop.clear()
			mapSourceState = null
			backdrop.update(null) // Do not resurrect the previous tab's capture when leaving the map.
		}
		mapBackdropActive = active
		fillAlphaState = if (active) fillAlpha else -1f
	}

	/** The source's window origin and size describe the complete SDK snapshot. */
	fun setMapBackdrop(source: View?, snapshot: Bitmap?) {
		if (!mapBackdropActive) return
		mapSourceState = source
		mapBackdrop.update(source, snapshot)
	}

	fun dispose() {
		mapBackdrop.clear()
		mapSourceState = null
		backdrop.update(null)
		hardwareBackdropState = null
		view.disposeComposition()
	}

	@Composable
	private fun HomeLiquidNavigationContent() {
		val selectedIndex = HomeNavigationTabs.indexOf(selectedTabState)
		// Cancels on map exit/source replacement/composition detach. Only map pixels are read;
		// source.draw cannot capture an SDK TextureView and is never used for this backdrop.
		LaunchedEffect(mapBackdropActive, mapSourceState) {
			// HyperOS and ColorOS reuse the SDK snapshot without a synchronous TextureView read each frame.
			if (style == LiquidGlassStyle.IOS && mapBackdropActive && mapSourceState != null) {
				while (true) {
					withFrameNanos { }
					mapBackdrop.captureLiveFrame()
				}
			}
		}
		val items = listOf(
			NavigationItem(androidx.compose.ui.res.stringResource(R.string.tab_home), androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_tab_rating)),
			NavigationItem(view.context.getString(R.string.messages), androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_tab_messages)),
			NavigationItem(view.context.getString(R.string.map_presence_title), androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_tab_map)),
			NavigationItem(view.context.getString(R.string.diaper), androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_tab_rating)),
			NavigationItem(view.context.getString(R.string.my_profile), androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_tab_rating)),
		)
		when (style) {
			LiquidGlassStyle.HYPEROS -> { HyperOsNavigationContent(items, selectedIndex); return }
			LiquidGlassStyle.COLOROS -> { ColorOsNavigationContent(items, selectedIndex); return }
			LiquidGlassStyle.IOS -> Unit
		}
		val iconTypes = intArrayOf(
			ItshoverNavigationIconView.ICON_HOME,
			ItshoverNavigationIconView.ICON_STAR,
		)
		val bottomPadding = with(LocalDensity.current) {
			if (bottomInsetState > 0) bottomInsetState.toDp() + 8.dp else 36.dp
		}

		Box(
			modifier = Modifier
				.fillMaxWidth()
				.onGloballyPositioned { backdrop.updateOriginInWindow(it.positionInWindow()) },
		) {
			IosLiquidGlassNavigationBar(
				items = items,
				selectedIndex = selectedIndex,
				onItemClick = { index -> onTabClick.accept(HomeNavigationTabs.ids[index]) },
				onItemLongClick = { index -> onTabLongClick.test(HomeNavigationTabs.ids[index]) },
				backdrop = currentBackdrop,
				isBlurActive = isRuntimeShaderSupported(),
				bottomPaddingOverride = bottomPadding,
				surfaceAlphaOverride = fillAlphaState,
				badge = { index ->
					when {
						index == HomeNavigationTabs.indexOf(R.id.tab_diaper) && diaperBadgeVisibleState -> ({ Badge { Text(androidx.compose.ui.res.stringResource(R.string.general_new_feature)) } })
						index == HomeNavigationTabs.indexOf(R.id.tab_profile) && !unreadBadgeState.isNullOrEmpty() -> ({ Badge { Text(unreadBadgeState.orEmpty()) } })
						else -> null
					}
				},
				iconContent = { index, selected, animationToken ->
					when (index) {
						HomeNavigationTabs.indexOf(R.id.tab_messages) -> Icon(
							modifier = Modifier.size(22.dp),
							painter = painterResource(R.drawable.ic_tab_messages),
							contentDescription = null,
							tint = LocalContentColor.current,
						)
						HomeNavigationTabs.indexOf(R.id.tab_map) -> Icon(
							modifier = Modifier.size(22.dp),
							painter = painterResource(R.drawable.ic_tab_map),
							contentDescription = null,
							tint = LocalContentColor.current,
						)
						HomeNavigationTabs.indexOf(R.id.tab_profile) -> AvatarIcon(avatarUrl, animationToken)
						HomeNavigationTabs.indexOf(R.id.tab_diaper) -> ItshoverIcon(iconTypes[1], animationToken)
						else -> ItshoverIcon(iconTypes[0], animationToken)
					}
				},
			)
		}
	}

	@Composable
	private fun ColorOsNavigationContent(items: List<NavigationItem>, selectedIndex: Int) = ProvideColorOsShaderCache {
		val tokens = remember { HomeNavigationTabs.ids.map { mutableIntStateOf(0) } }
		val tabs = items.mapIndexed { index, item ->
			val tab = HomeNavigationTabs.ids[index]
			val badge: (@Composable () -> Unit)? = when {
				tab == R.id.tab_diaper && diaperBadgeVisibleState -> ({ Badge { Text(androidx.compose.ui.res.stringResource(R.string.general_new_feature)) } })
				tab == R.id.tab_profile && !unreadBadgeState.isNullOrEmpty() -> ({ Badge { Text(unreadBadgeState.orEmpty()) } })
				else -> null
			}
			ColorOsNavigationItem(item.label, icon = { tint ->
				val token = tokens[index].intValue
				CompositionLocalProvider(LocalContentColor provides tint) {
					when (tab) {
						R.id.tab_profile -> AvatarIcon(avatarUrl, token, 24)
						R.id.tab_diaper -> ItshoverIcon(ItshoverNavigationIconView.ICON_STAR, token, 24)
						R.id.tab_home -> ItshoverIcon(ItshoverNavigationIconView.ICON_HOME, token, 24)
						else -> Icon(imageVector = item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
					}
				}
			}, badge = badge)
		}
		ColorOsFloatingNavigation(
			items = tabs, selectedIndex = selectedIndex, isDark = isInDarkTheme(),
			backdrop = if (mapBackdropActive) mapBackdrop.colorOs else hardwareBackdropState?.colorOs,
			bottomInset = with(LocalDensity.current) { bottomInsetState.toDp() },
			onSelect = { index -> tokens[index].intValue++; onTabClick.accept(HomeNavigationTabs.ids[index]) },
			onItemLongClick = { index -> onTabLongClick.test(HomeNavigationTabs.ids[index]) },
		)
	}

	@Composable
	private fun HyperOsNavigationContent(items: List<NavigationItem>, selectedIndex: Int) {
		val tokens = remember { HomeNavigationTabs.ids.map { mutableIntStateOf(0) } }
		val glassItems = items.mapIndexed { index, item ->
			val tab = HomeNavigationTabs.ids[index]
			val badge: (@Composable () -> Unit)? = when {
				tab == R.id.tab_diaper && diaperBadgeVisibleState -> ({ Badge { Text(androidx.compose.ui.res.stringResource(R.string.general_new_feature)) } })
				tab == R.id.tab_profile && !unreadBadgeState.isNullOrEmpty() -> ({ Badge { Text(unreadBadgeState.orEmpty()) } })
				else -> null
			}
			GlassNavigationItem(icon = item.icon, label = item.label, badge = badge, iconContent = { tint ->
				val token = tokens[index].intValue
				CompositionLocalProvider(LocalContentColor provides tint) {
					when (tab) {
						R.id.tab_profile -> AvatarIcon(avatarUrl, token, 25)
						R.id.tab_diaper -> ItshoverIcon(ItshoverNavigationIconView.ICON_STAR, token, 25)
						R.id.tab_home -> ItshoverIcon(ItshoverNavigationIconView.ICON_HOME, token, 25)
						else -> Icon(imageVector = item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(25.dp))
					}
				}
			})
		}
		val sampled = if (mapBackdropActive) mapBackdrop.hyperOs
			else hardwareBackdropState?.takeIf { it.ready }
		// AppKit consumes WindowInsets before the Compose child. Use the same placement rule
		// as the example, with the inset this controller receives from the native host.
		val bottomPadding = with(LocalDensity.current) { glassNavigationBottomPadding(bottomInsetState.toDp()) }
		GlassNavigationBar(
			items = glassItems,
			selectedIndex = selectedIndex,
			onSelect = { index ->
				tokens[index].intValue++
				onTabClick.accept(HomeNavigationTabs.ids[index])
			},
			onItemLongClick = { index -> onTabLongClick.test(HomeNavigationTabs.ids[index]) },
			backdrop = sampled,
			defaultWindowInsetsPadding = false,
			modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = bottomPadding),
		)
	}
}

@Composable
private fun ItshoverIcon(iconType: Int, animationToken: Int, iconSize: Int = 22) {
	val tint = LocalContentColor.current.toArgb()
	var iconView by remember { mutableStateOf<ItshoverNavigationIconView?>(null) }
	var consumedToken by remember { mutableIntStateOf(animationToken) }
	AndroidView(
		modifier = Modifier.size(iconSize.dp),
		factory = { context ->
			ItshoverNavigationIconView(context).apply {
				this.iconType = iconType
				iconView = this
			}
		},
		update = { iconView ->
			iconView.setIconColor(tint)
		},
	)
	LaunchedEffect(animationToken, iconView) {
		if (animationToken > consumedToken) {
			consumedToken = animationToken
			iconView?.playAnimation()
		}
	}
}

@Composable
private fun AvatarIcon(avatarUrl: String?, animationToken: Int, iconSize: Int = 22) {
	var imageView by remember { mutableStateOf<ImageView?>(null) }
	var consumedToken by remember { mutableIntStateOf(animationToken) }
	AndroidView(
		modifier = Modifier.size(iconSize.dp),
		factory = { context ->
			ImageView(context).apply {
				imageView = this
				layoutParams = ViewGroup.LayoutParams(V.dp(iconSize.toFloat()), V.dp(iconSize.toFloat()))
				scaleType = ImageView.ScaleType.CENTER_CROP
				outlineProvider = OutlineProviders.OVAL
				clipToOutline = true
				setImageResource(R.drawable.image_placeholder)
				if (!avatarUrl.isNullOrEmpty()) {
					org.joinmastodon.android.ui.utils.NBWImageRequests.load(this, drawable, org.joinmastodon.android.ui.utils.NBWImageRequests.current(UrlImageLoaderRequest(avatarUrl, V.dp(24f), V.dp(24f))))
				}
			}
		},
	)
	LaunchedEffect(animationToken, imageView) {
		if (animationToken > consumedToken) {
			consumedToken = animationToken
			imageView?.let { avatar ->
				avatar.animate().cancel()
				avatar.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).withEndAction {
					avatar.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
				}.start()
			}
		}
	}
}
