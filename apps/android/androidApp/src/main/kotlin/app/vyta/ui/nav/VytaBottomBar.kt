package app.vyta.ui.nav

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

private val LabelMinSize = 10.sp
private const val HIDE_LABELS_FONT_SCALE = 1.5f
private val LabelMaxSize = 12.sp

/** Bottom navigation in brand tokens: the selected tab sits in a soft accent pill; selection is also a state. */
@Composable
fun VytaBottomBar(
    selected: MainTab?,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    // At 150 % and more even a 10 sp label does not fit three tabs: icons only (the names stay for TalkBack).
    val showLabels = LocalDensity.current.fontScale < HIDE_LABELS_FONT_SCALE
    NavigationBar(modifier = modifier, containerColor = colors.surf, contentColor = colors.ink) {
        MainTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                alwaysShowLabel = showLabels,
                icon = {
                    val icon = if (tab == selected) tab.selectedIcon else tab.icon
                    // With the label hidden the icon carries the name for TalkBack.
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = if (showLabels) null else stringResource(tab.label),
                    )
                },
                // M3 still draws the selected tab's label when alwaysShowLabel = false, so drop the label slot
                // entirely at large font scales.
                label =
                    if (showLabels) {
                        {
                            Text(
                                text = stringResource(tab.label),
                                maxLines = 1,
                                softWrap = false,
                                autoSize =
                                    TextAutoSize.StepBased(minFontSize = LabelMinSize, maxFontSize = LabelMaxSize),
                            )
                        }
                    } else {
                        null
                    },
                colors =
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.ink,
                        selectedTextColor = colors.ink,
                        indicatorColor = colors.accentSoft,
                        unselectedIconColor = colors.sec,
                        unselectedTextColor = colors.sec,
                    ),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun BottomBarPreview() {
    VytaTheme { VytaBottomBar(selected = MainTab.Diary, onSelect = {}) }
}
