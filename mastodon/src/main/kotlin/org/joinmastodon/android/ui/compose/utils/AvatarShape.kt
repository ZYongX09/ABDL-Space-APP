package org.joinmastodon.android.ui.compose.utils

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse

internal fun Modifier.clipAvatar(): Modifier = drawWithCache {
	val mask = avatarPath(size)
	onDrawWithContent {
		clipPath(mask) { this@onDrawWithContent.drawContent() }
	}
}

private fun avatarPath(size: Size): Path = Path().apply {
	AvatarSuperellipse.setPath(asAndroidPath(), 0f, 0f, size.width, size.height)
}
