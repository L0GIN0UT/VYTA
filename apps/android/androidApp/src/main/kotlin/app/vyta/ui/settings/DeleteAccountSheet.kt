@file:Suppress("MatchingDeclarationName") // the screen's test tags sit beside it

package app.vyta.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.presentation.profile.AccountDataProblem
import app.vyta.shared.presentation.profile.DeleteAccountEvent
import app.vyta.shared.presentation.profile.DeleteAccountUiState
import app.vyta.shared.presentation.profile.DeleteAccountViewModel
import app.vyta.ui.components.VytaDestructiveButton
import app.vyta.ui.components.VytaPasswordToggle
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel

object DeleteTags {
    const val EXPORT_FIRST = "delete_export_first"
    const val CONFIRM = "delete_confirm"
    const val PASSWORD = "delete_password"
    const val DELETE = "delete_forever"
    const val STAY = "delete_stay"
    const val PROBLEM = "delete_problem"
    const val OFFLINE = "delete_offline"
}

@Composable
fun DeleteAccountSheetRoot(onDismiss: () -> Unit, onExport: () -> Unit) {
    val viewModel = koinViewModel<DeleteAccountViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    // However the sheet is dismissed (stay, back, swipe) the typed password does not outlive it. Sent from the dismiss
    // path, not on disposal: a rotation also disposes the composition and must not wipe what was typed.
    val leave = {
        viewModel.onEvent(DeleteAccountEvent.Dismissed)
        onDismiss()
    }
    SheetHost(onDismiss = leave, secure = true) { dismiss ->
        DeleteAccountContent(
            state = state,
            onEvent = viewModel::onEvent,
            onStay = dismiss,
            onExport = onExport,
        )
    }
}

@Composable
fun DeleteAccountContent(
    state: DeleteAccountUiState,
    onEvent: (DeleteAccountEvent) -> Unit,
    onStay: () -> Unit,
    onExport: () -> Unit,
) {
    var passwordShown by remember { mutableStateOf(false) }
    SheetTitle(stringResource(R.string.delete_title))
    Caption(stringResource(R.string.delete_lead))
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        listOf(R.string.delete_item_data, R.string.delete_item_foods, R.string.delete_item_photos).forEach {
            Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                Text(text = "•", style = MaterialTheme.typography.bodyMedium, color = VytaTheme.colors.sec)
                Text(
                    text = stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = VytaTheme.colors.ink,
                )
            }
        }
    }
    // Two hairlines instead of a card: a card on a sheet of the same colour disappears, and the row's text must start
    // at the same x (16 dp) as the list above it and the checkbox below.
    Column {
        HorizontalDivider(color = VytaTheme.colors.line)
        NavRow(
            title = stringResource(R.string.delete_export_title),
            hint = stringResource(R.string.delete_export_hint),
            icon = R.drawable.ic_ph_cloud_arrow_down,
            onClick = onExport,
            horizontalPadding = 0.dp,
            modifier = Modifier.testTag(DeleteTags.EXPORT_FIRST),
        )
        HorizontalDivider(color = VytaTheme.colors.line)
    }
    ConfirmRow(state, onEvent)
    // The server asks for the account password: a stolen unlocked phone must not be able to erase the account.
    VytaTextField(
        value = state.password,
        onValueChange = { onEvent(DeleteAccountEvent.PasswordChanged(it)) },
        label = stringResource(R.string.delete_password_label),
        errorText =
            if (state.problem ==
                AccountDataProblem.WRONG_PASSWORD
            ) {
                stringResource(R.string.delete_password_wrong)
            } else {
                null
            },
        readOnly = state.deleting,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        passwordToggle =
            VytaPasswordToggle(
                shown = passwordShown,
                showDescription = stringResource(R.string.auth_password_show),
                hideDescription = stringResource(R.string.auth_password_hide),
                onToggle = { passwordShown = !passwordShown },
            ),
        modifier = Modifier.fillMaxWidth().testTag(DeleteTags.PASSWORD),
    )
    ProblemLine(state)
    VytaPrimaryButton(
        text = stringResource(R.string.delete_stay),
        onClick = onStay,
        modifier = Modifier.fillMaxWidth().testTag(DeleteTags.STAY),
    )
    VytaDestructiveButton(
        text = stringResource(if (state.deleting) R.string.delete_deleting else R.string.delete_forever),
        onClick = { onEvent(DeleteAccountEvent.Delete) },
        enabled = state.canDelete,
        modifier = Modifier.fillMaxWidth().testTag(DeleteTags.DELETE),
    )
    // The button explains itself: which of the two conditions is still missing.
    if (state.online && !state.deleting) {
        when {
            !state.confirmed -> Caption(stringResource(R.string.delete_why_disabled))
            state.password.isEmpty() -> Caption(stringResource(R.string.delete_why_password))
        }
    }
}

/** The checkbox sits level with the FIRST line of its text, however many lines the text takes. */
@Composable
private fun ConfirmRow(state: DeleteAccountUiState, onEvent: (DeleteAccountEvent) -> Unit) {
    val style = MaterialTheme.typography.bodyMedium
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .toggleable(
                    value = state.confirmed,
                    enabled = !state.deleting,
                    role = Role.Checkbox,
                    onValueChange = { onEvent(DeleteAccountEvent.ToggleConfirmed) },
                ).testTag(DeleteTags.CONFIRM),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Box(modifier = Modifier.size(VytaSpacing.MinTouchTarget), contentAlignment = Alignment.Center) {
            Checkbox(checked = state.confirmed, onCheckedChange = null)
        }
        Text(
            text = stringResource(R.string.delete_confirm),
            style = style,
            color = VytaTheme.colors.ink,
            modifier = Modifier.padding(top = ((VytaSpacing.MinTouchTarget - lineHeight) / 2).coerceAtLeast(0.dp)),
        )
    }
}

@Composable
private fun ProblemLine(state: DeleteAccountUiState) {
    val text =
        when {
            !state.online -> {
                R.string.delete_offline
            }

            state.problem == AccountDataProblem.LAST_ADMIN -> {
                R.string.delete_last_admin
            }

            state.problem == AccountDataProblem.SESSION_EXPIRED -> {
                R.string.delete_session_expired
            }

            state.problem == AccountDataProblem.TRY_AGAIN || state.problem == AccountDataProblem.RATE_LIMITED -> {
                R.string.delete_failed
            }

            else -> {
                return
            }
        }
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = if (state.online) VytaTheme.colors.error else VytaTheme.colors.sec,
        modifier =
            Modifier
                .padding(
                    vertical = VytaSpacing.Xs,
                ).testTag(if (state.online) DeleteTags.PROBLEM else DeleteTags.OFFLINE),
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun DeletePreview() {
    SheetPreviewFrame { DeleteAccountContent(DeleteAccountUiState(), {}, {}, {}) }
}

@VytaPhonePreviews
@Composable
private fun DeleteConfirmedPreview() {
    SheetPreviewFrame {
        DeleteAccountContent(DeleteAccountUiState(confirmed = true, password = "x"), {}, {}, {})
    }
}

@VytaPhonePreviews
@Composable
private fun DeleteOfflinePreview() {
    SheetPreviewFrame {
        DeleteAccountContent(DeleteAccountUiState(confirmed = true, password = "x", online = false), {}, {}, {})
    }
}

@VytaPhonePreviews
@Composable
private fun DeleteFailedPreview() {
    SheetPreviewFrame {
        DeleteAccountContent(
            DeleteAccountUiState(confirmed = true, password = "x", problem = AccountDataProblem.TRY_AGAIN),
            {},
            {},
            {},
        )
    }
}
