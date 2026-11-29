package app.vyta.ui.nav

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.vyta.R

/** The three tabs of the main graph. [route] is the typed route object that is navigated to. */
enum class MainTab(
    val route: Any,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    Diary(DiaryRoute, R.string.nav_diary, R.drawable.ic_ph_fork_knife),
    Progress(ProgressRoute, R.string.nav_progress, R.drawable.ic_ph_chart_line_up),
    Profile(ProfileRoute, R.string.nav_profile, R.drawable.ic_ph_user_circle),
}
