package app.vyta.ui.auth

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val BadgeSize = 48.dp
private val BadgeIconSize = 26.dp
private const val SECONDS_PER_MINUTE = 60

/**
 * Frame of every auth and onboarding screen with a docked action: scrollable content over an opaque bottom bar
 * (own background and a hairline on top), so a long text at 200 % font never hides the button.
 */
@Composable
fun AuthFrame(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = { VytaTopBar(onBack = onBack) },
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
    ) {
        topBar()
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
            content = content,
        )
        if (bottomBar != null) {
            HorizontalDivider(color = colors.dockLine)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(colors.bg)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.M),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = bottomBar,
            )
        }
    }
}

/** Round icon badge, headline and an optional explanation: the head of a step. */
@Composable
fun AuthHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
) {
    val colors = VytaTheme.colors
    // 4 dp in from the screen inset: the same x as the field labels under it (board: header 20, label 4 + 16).
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Xs),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        if (icon != null) {
            Box(
                modifier =
                    Modifier
                        .size(
                            BadgeSize,
                        ).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    tint = colors.accentText,
                    modifier = Modifier.size(BadgeIconSize),
                )
            }
            Box(modifier = Modifier.height(VytaSpacing.Xs))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        if (subtitle != null) {
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
        }
    }
}

/** "14:59" for a countdown in seconds; minutes are not capped, so an hour reads "60:00". */
fun formatCountdown(seconds: Int): String {
    val clamped = seconds.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", clamped / SECONDS_PER_MINUTE, clamped % SECONDS_PER_MINUTE)
}

/** Local wall-clock time ("15:40") of an instant, in the device's zone and 24 h style of the locale. */
fun formatClock(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date(epochMillis))
