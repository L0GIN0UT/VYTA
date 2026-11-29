package app.vyta.ui.nav

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

private val LabelMinSize = 10.sp
private val LabelMaxSize = 12.sp

/** Bottom navigation in brand tokens: the selected tab sits in a soft accent pill; selection is also a state. */
@Composable
fun VytaBottomBar(
    selected: MainTab?,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    NavigationBar(modifier = modifier, containerColor = colors.surf, contentColor = colors.ink) {
        MainTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = {
                    val icon = if (tab == selected) tab.selectedIcon else tab.icon
                    Icon(painter = painterResource(icon), contentDescription = null)
                },
                label = {
                    Text(
                        text = stringResource(tab.label),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = LabelMinSize, maxFontSize = LabelMaxSize),
                    )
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
