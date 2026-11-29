package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val BackIconSize = 24.dp
private val SegmentHeight = 4.dp

/** Step progress of a multi-step flow ("Шаг 2 из 4"); [description] is the spoken form. */
data class VytaStepProgress(
    val current: Int,
    val total: Int,
    val description: String,
)

/**
 * Top bar of pushed screens: 48 dp back button, optional title, optional step progress and trailing actions.
 * The bar sits on the screen background (no elevation, no divider); system-bar insets are the caller's job.
 */
@Composable
fun VytaTopBar(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String? = null,
    progress: VytaStepProgress? = null,
    backDescription: String = stringResource(R.string.action_back),
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = VytaTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(
                        min = VytaSpacing.MinTouchTarget,
                    ).padding(horizontal = VytaSpacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(
                    modifier =
                        Modifier
                            .size(VytaSpacing.MinTouchTarget)
                            .clip(VytaShapes.Button)
                            .clickable(role = Role.Button, onClick = onBack)
                            .semantics { contentDescription = backDescription },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_ph_caret_left),
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(BackIconSize),
                    )
                }
            }
            Text(
                text = title.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(horizontal = VytaSpacing.S)
                        .semantics { if (title != null) heading() },
            )
            actions()
        }
        if (progress != null) StepProgressBar(progress)
    }
}

@Composable
private fun StepProgressBar(progress: VytaStepProgress) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S)
                .semantics(mergeDescendants = true) {
                    stateDescription = progress.description
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(
                            progress.current.toFloat(),
                            1f..progress.total.toFloat(),
                            // Positions strictly between the first and the last step.
                            (progress.total - 2).coerceAtLeast(0),
                        )
                },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        repeat(progress.total) { index ->
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .size(width = 0.dp, height = SegmentHeight)
                        .clip(VytaShapes.Chip)
                        .background(if (index < progress.current) colors.accent else colors.track),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun TopBarPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            VytaTopBar(onBack = {}, title = "Овсянка на молоке с ягодами и орехами")
            VytaTopBar(onBack = {}, progress = VytaStepProgress(2, 4, "Шаг 2 из 4"))
            VytaTopBar(onBack = null, title = "Профиль")
        }
    }
}
