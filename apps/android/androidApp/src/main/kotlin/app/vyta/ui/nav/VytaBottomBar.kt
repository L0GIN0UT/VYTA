package app.vyta.ui.nav

import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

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
                icon = { Icon(painter = painterResource(tab.icon), contentDescription = null) },
                label = { Text(stringResource(tab.label)) },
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
