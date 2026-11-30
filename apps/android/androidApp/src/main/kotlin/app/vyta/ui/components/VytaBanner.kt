package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val BannerBorder = 1.dp
private val ErrorBannerBorder = 1.5.dp
private val MinTextColumnWidth = 160.dp
private const val NO_ACTION_ICON_FONT_SCALE = 1.3f
private val BannerIconSize = 22.dp

/** Centres the icon on the first line of the text: (36 dp text row - 22 dp icon) / 2. */
private val BannerIconTop = 7.dp
private val ActionIconSize = 18.dp
private val BannerRadius = 16.dp
private val BannerGap = 10.dp
private val BannerPaddingVertical = 8.dp
private val BannerPaddingStart = 14.dp

/** Optional text action of a banner ("Повторить"); a 48 dp target. */
data class VytaBannerAction(
    val label: String,
    val onClick: () -> Unit,
)

/** Calm: status that loses nothing (offline). Error: something failed and needs the user's attention. */
enum class VytaBannerTone { Calm, Error }

/**
 * Status strip (offline, unsent records, a failed request). A live region, so a screen reader announces it when it
 * appears: polite for [VytaBannerTone.Calm], assertive for [VytaBannerTone.Error] unless [assertive] says otherwise
 * (a screen that already shows the error when it opens asks for polite, so it is not shouted at the user).
 * Calm is deliberately not an error
 * style: the data is safe on the phone, nothing is lost. Error keeps the surface and gets a 1.5 dp error border and
 * an error icon, so it never relies on colour alone.
 *
 * The [action] sits beside the text when the text keeps at least 160 dp, otherwise under it, aligned to the end.
 */
@Composable
fun VytaBanner(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    @DrawableRes icon: Int = R.drawable.ic_ph_wifi_slash,
    action: VytaBannerAction? = null,
    tone: VytaBannerTone = VytaBannerTone.Calm,
    assertive: Boolean = tone == VytaBannerTone.Error,
) {
    val colors = VytaTheme.colors
    val isError = tone == VytaBannerTone.Error
    val shape = RoundedCornerShape(BannerRadius)
    // The icon, then the text with the action beside it when it fits, else under it (see FitRow): a long message
    // never squeezes the action, and at 100 % on a 360 dp phone a short status stays on one line.
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(shape)
                .background(colors.surf2)
                .border(
                    if (isError) ErrorBannerBorder else BannerBorder,
                    if (isError) colors.error else colors.dockLine,
                    shape,
                ).padding(
                    start = BannerPaddingStart,
                    end = if (action != null) VytaSpacing.Xs else BannerPaddingStart,
                    // With an action the 48 dp action sets the height; the text pads itself.
                    top = if (action != null) 0.dp else BannerPaddingVertical,
                    bottom = if (action != null) 0.dp else BannerPaddingVertical,
                ).semantics {
                    liveRegion = if (assertive) LiveRegionMode.Assertive else LiveRegionMode.Polite
                },
        horizontalArrangement = Arrangement.spacedBy(BannerGap),
        // Top-aligned: when the text wraps or the action stacks, the icon stays on the first text line.
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(if (isError) R.drawable.ic_ph_warning_circle else icon),
            contentDescription = null,
            tint = if (isError) colors.error else colors.sec,
            modifier = Modifier.padding(top = BannerIconTop).size(BannerIconSize),
        )
        FitRow(
            modifier = Modifier.weight(1f),
            mode = FitRowMode.LeadingFill,
            horizontalGap = VytaSpacing.S,
            verticalGap = 0.dp,
            minLeadingWidth = MinTextColumnWidth,
        ) {
            Column(modifier = Modifier.padding(vertical = if (action != null) VytaSpacing.S else 0.dp)) {
                if (title != null) {
                    Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (title != null) colors.sec else colors.ink,
                )
            }
            if (action != null) BannerAction(action)
        }
    }
}

@Composable
private fun BannerAction(action: VytaBannerAction) {
    val colors = VytaTheme.colors
    // The arrow is a nicety: at a large font it only takes room from the label.
    val showIcon = LocalDensity.current.fontScale < NO_ACTION_ICON_FONT_SCALE
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .clickable(role = Role.Button, onClick = action.onClick)
                .padding(horizontal = VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showIcon) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_arrow_clockwise),
                contentDescription = null,
                tint = colors.accentText,
                modifier = Modifier.size(ActionIconSize),
            )
        }
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.accentText,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@VytaPreviews
@Composable
private fun BannerPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            VytaBanner(text = "Нет сети: записи сохраняются на телефоне и отправятся позже")
            VytaBanner(
                title = "Не все записи отправлены",
                text = "Сервер не принял часть записей. Можно отправить их ещё раз.",
                icon = R.drawable.ic_ph_cloud_warning,
                action = VytaBannerAction("Повторить", {}),
            )
            VytaBanner(
                title = "Не удалось связаться с сервером",
                text = "Проверьте интернет и попробуйте ещё раз. Почта и пароль остались в полях.",
                action = VytaBannerAction("Повторить", {}),
                tone = VytaBannerTone.Error,
            )
        }
    }
}
