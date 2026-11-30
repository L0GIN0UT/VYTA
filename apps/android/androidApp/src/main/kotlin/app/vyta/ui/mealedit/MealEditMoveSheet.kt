package app.vyta.ui.mealedit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.SlotChoice
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaSheetBody
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val SheetRowHeight = 56.dp

/** "Перенести в…": the item and its calories, one 56 dp row per other meal (with what it holds) and "Отмена". */
@Composable
internal fun MealEditMoveSheet(
    item: DiaryItem,
    targets: List<SlotChoice>,
    onEvent: (MealEditEvent) -> Unit,
) {
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    VytaBottomSheet(onDismiss = { onEvent(MealEditEvent.DismissMove) }) { dismiss ->
        VytaSheetBody(
            title = stringResource(R.string.meal_edit_move_title),
            message = stringResource(R.string.meal_edit_move_message, name, NumberFormat.integer(item.kcal)),
        ) {
            Column {
                targets.forEach { target ->
                    SheetRow(
                        modifier = Modifier.testTag(MealEditTags.target(target.key)),
                        onClick = { dismiss { onEvent(MealEditEvent.MoveTo(target.key)) } },
                    ) {
                        Text(
                            text = target.name ?: stringResource(R.string.diary_meal_generic),
                            style = MaterialTheme.typography.titleMedium,
                            color = VytaTheme.colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text =
                                if (target.isEmpty) {
                                    stringResource(R.string.meal_edit_target_empty)
                                } else {
                                    stringResource(R.string.meal_edit_target_kcal, NumberFormat.integer(target.kcal))
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = VytaTheme.colors.sec,
                        )
                    }
                }
                SheetRow(modifier = Modifier.testTag(MealEditTags.MOVE_CANCEL), onClick = { dismiss(null) }) {
                    Text(
                        text = stringResource(R.string.meal_edit_cancel),
                        style = MaterialTheme.typography.titleMedium,
                        color = VytaTheme.colors.accentText,
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetRow(
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    HorizontalDivider(color = VytaTheme.colors.dockLine)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = SheetRowHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M, Alignment.Start),
        content = content,
    )
}
