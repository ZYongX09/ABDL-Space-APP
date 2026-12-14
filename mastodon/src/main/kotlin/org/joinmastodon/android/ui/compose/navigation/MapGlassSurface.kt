package org.joinmastodon.android.ui.compose.navigation

import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.GlobalUserPreferences
import org.joinmastodon.android.GlobalUserPreferences.LiquidGlassStyle
import org.joinmastodon.android.R
import org.joinmastodon.android.ui.compose.navigation.liquid.iosIndicatorSpecular
import org.joinmastodon.android.ui.compose.navigation.liquid.lens
import org.joinmastodon.android.ui.compose.navigation.liquid.vibrancy
import org.joinmastodon.android.ui.glass.coloros.colorOsColors
import org.joinmastodon.android.ui.glass.coloros.colorOsFloatingMaterial
import org.joinmastodon.android.ui.glass.coloros.colorOsFloatingShadow
import org.joinmastodon.android.ui.glass.coloros.colorOsPopupMaterial
import org.joinmastodon.android.ui.glass.coloros.effect.MaterialStrokePresets
import org.joinmastodon.android.ui.glass.coloros.effect.materialStroke
import org.joinmastodon.android.ui.glass.coloros.shader.ProvideColorOsShaderCache
import org.joinmastodon.android.ui.glass.hyperos.glass.glassPanel
import org.joinmastodon.android.ui.glass.hyperos.material.GlassEdgeStrokes
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterials
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import org.joinmastodon.android.ui.map.MapGlassPolicy
import org.joinmastodon.android.ui.utils.UiUtils
import org.joinmastodon.android.ui.utils.UiUtils.isDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop

/** Native map samples never include the overlay itself. Content remains fully opaque. */
class MapGlassSurface(context: Context, radiusDp: Int, private val largePanel: Boolean, private val fillAlphaOverride: Float) {
	private var frames by mutableStateOf<MapNavigationBackdrop?>(null)
	private var style by mutableStateOf<LiquidGlassStyle?>(null)
	private var cornerRadiusDp by mutableStateOf(radiusDp.toFloat())
	private val surfaceColor = Color(UiUtils.getThemeColor(context, R.attr.colorM3Surface))
	private val outlineColor = Color(UiUtils.getThemeColor(context, R.attr.colorM3OutlineVariant))
	val view = ComposeView(context).apply {
		setBackgroundColor(AndroidColor.TRANSPARENT)
		isClickable = false
		importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
		setContent { WithIsolatedGlassShaderCache { Surface() } }
	}

	fun update(source: MapNavigationBackdrop?) {
		frames = source
		style = GlobalUserPreferences.getActiveLiquidGlassStyle()
	}

	fun setCornerRadius(radiusDp: Float) { cornerRadiusDp = radiusDp.coerceAtLeast(0f) }

	fun dispose() {
		frames = null
		view.disposeComposition()
	}

	@Composable
	private fun Surface() {
		val shape = RoundedCornerShape(cornerRadiusDp.dp)
		val darkTheme = isDarkTheme()
		val source = frames
		val liquid = source != null && MapGlassPolicy.supportsLiquid(android.os.Build.VERSION.SDK_INT,
			view.isHardwareAccelerated, style != null, source.hasFrame)
		val fill = surfaceColor.copy(alpha = when {
			fillAlphaOverride >= 0f && liquid -> fillAlphaOverride
			liquid -> MapGlassPolicy.liquidSurfaceAlpha(darkTheme, largePanel)
			else -> MapGlassPolicy.surfaceAlpha(false, largePanel)
		})
		if (liquid && style == LiquidGlassStyle.COLOROS) {
			ProvideColorOsShaderCache {
				val colors = colorOsColors(darkTheme)
				val radius = cornerRadiusDp.dp
				val backdrop = source.colorOs
				Box(Modifier.fillMaxSize().then(if (largePanel) {
					Modifier.colorOsPopupMaterial(backdrop, colors, radius)
						.materialStroke(MaterialStrokePresets.popup(darkTheme), radius)
				} else Modifier.colorOsFloatingShadow(radius).colorOsFloatingMaterial(backdrop, darkTheme, radius)))
			}
			return
		}
		if (liquid && style == LiquidGlassStyle.HYPEROS) {
			val glassShape = remember(cornerRadiusDp) { GlassShape(cornerRadiusDp.dp) }
			val material = if (largePanel) GlassMaterials.popupViewGlass(darkTheme) else GlassMaterials.puredThinGlass(darkTheme)
			Box(Modifier.fillMaxSize().glassPanel(
				backdrop = source.hyperOs,
				shape = glassShape,
				material = material,
				stroke = if (darkTheme) GlassEdgeStrokes.SmallDark else GlassEdgeStrokes.SmallLight,
				shading = false,
				fallback = Modifier.background(if (darkTheme) Color(0xFF2C2C2C) else Color.White, shape),
			))
			return
		}
		val material = if (liquid) liquidMaterial(source, shape, fill) else Modifier.background(fill, shape)
		Box(Modifier.fillMaxSize().then(material)
			.border(.75.dp, outlineColor.copy(alpha = if (liquid) .45f else .65f), shape))
	}
}

/** Only reached on API33+ hardware rendering; low API code never constructs a shader. */
@Composable
private fun liquidMaterial(backdrop: Backdrop, shape: RoundedCornerShape, fill: Color): Modifier {
	val highlight = rememberIsolatedGlassHighlight(iosIndicatorSpecular, extraDegrees = -45f)
	return Modifier.drawBackdrop(
		backdrop = backdrop,
		shape = { shape },
		effects = {
			vibrancy()
			blur(MapGlassPolicy.BLUR_DP.dp.toPx(), MapGlassPolicy.BLUR_DP.dp.toPx())
			lens(refractionHeight = MapGlassPolicy.REFRACTION_HEIGHT_DP.dp.toPx(), refractionAmount = MapGlassPolicy.REFRACTION_AMOUNT_DP.dp.toPx())
		},
		highlight = { highlight.value.copy(alpha = MapGlassPolicy.HIGHLIGHT_ALPHA) },
		onDrawSurface = { drawRect(fill) },
	)
}
