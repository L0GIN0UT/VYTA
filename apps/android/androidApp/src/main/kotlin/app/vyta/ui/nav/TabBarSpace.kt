package app.vyta.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Height of the Material 3 navigation bar without the system inset under it. */
internal val TabBarHeight = 80.dp

/**
 * Room the bottom bar takes (its height plus the navigation-bar inset). Only the tab roots keep it free: a constant,
 * so no screen is resized when the bar slides in or out on the way to or from a pushed screen.
 */
val LocalTabBarSpace = staticCompositionLocalOf { 0.dp }

/** A tab root: its content ends above the bottom bar. */
@Composable
fun TabRoot(
    modifier: Modifier = Modifier,
    space: Dp = LocalTabBarSpace.current,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxSize().padding(bottom = space), content = content)
}
