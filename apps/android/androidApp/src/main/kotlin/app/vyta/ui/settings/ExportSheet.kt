@file:Suppress("MatchingDeclarationName") // the screen's test tags sit beside it

package app.vyta.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.account.ExportFile
import app.vyta.shared.account.ExportFormat
import app.vyta.shared.presentation.profile.AccountDataProblem
import app.vyta.shared.presentation.profile.ExportEffect
import app.vyta.shared.presentation.profile.ExportEvent
import app.vyta.shared.presentation.profile.ExportUiState
import app.vyta.shared.presentation.profile.ExportViewModel
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel
import java.io.File

object ExportTags {
    const val JSON = "export_json"
    const val CSV = "export_csv"
    const val GO = "export_go"
    const val CANCEL = "export_cancel"
    const val ERROR = "export_error"
}

@Composable
fun ExportSheetRoot(onDismiss: () -> Unit) {
    val viewModel = koinViewModel<ExportViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SheetHost(onDismiss = onDismiss) { dismiss ->
        LaunchedEffect(viewModel) {
            viewModel.effects.collect { effect ->
                if (effect is ExportEffect.Share) {
                    share(context, effect.files)
                    dismiss()
                }
            }
        }
        ExportSheetContent(state, viewModel::onEvent, onCancel = {
            viewModel.onEvent(ExportEvent.Cancel)
            dismiss()
        })
    }
}

@Composable
fun ExportSheetContent(
    state: ExportUiState,
    onEvent: (ExportEvent) -> Unit,
    onCancel: () -> Unit,
) {
    SheetTitle(stringResource(R.string.export_title))
    OptionCard(
        selected = state.format == ExportFormat.JSON,
        onSelect = { onEvent(ExportEvent.SelectFormat(ExportFormat.JSON)) },
        modifier = Modifier.testTag(ExportTags.JSON),
    ) {
        Text(
            text = stringResource(R.string.export_json_title),
            style = MaterialTheme.typography.titleSmall,
            color = app.vyta.ui.theme.VytaTheme.colors.ink,
        )
        Caption(stringResource(R.string.export_json_hint))
    }
    OptionCard(
        selected = state.format == ExportFormat.CSV,
        onSelect = { onEvent(ExportEvent.SelectFormat(ExportFormat.CSV)) },
        modifier = Modifier.testTag(ExportTags.CSV),
    ) {
        Text(
            text = stringResource(R.string.export_csv_title),
            style = MaterialTheme.typography.titleSmall,
            color = app.vyta.ui.theme.VytaTheme.colors.ink,
        )
        Caption(stringResource(R.string.export_csv_hint))
    }
    state.problem?.let {
        Text(
            text =
                stringResource(
                    if (it == AccountDataProblem.RATE_LIMITED) R.string.export_rate_limited else R.string.export_error,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = app.vyta.ui.theme.VytaTheme.colors.error,
            modifier = Modifier.testTag(ExportTags.ERROR),
        )
    } ?: Caption(stringResource(R.string.export_share_note))
    val format =
        stringResource(
            if (state.format ==
                ExportFormat.CSV
            ) {
                R.string.export_csv_name
            } else {
                R.string.export_json_name
            },
        )
    VytaPrimaryButton(
        text =
            when {
                state.problem != null -> stringResource(R.string.export_retry)
                else -> stringResource(R.string.export_download, format)
            },
        onClick = { onEvent(ExportEvent.Start) },
        enabled = !state.busy,
        busyLabel = if (state.busy) stringResource(R.string.export_busy) else null,
        modifier = Modifier.fillMaxWidth().testTag(ExportTags.GO),
    )
    VytaTextButton(
        text = stringResource(R.string.settings_cancel),
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth().testTag(ExportTags.CANCEL),
    )
}

/** Writes the files to the cache and offers them to the system share sheet; nothing is uploaded anywhere. */
private fun share(context: Context, files: List<ExportFile>) {
    val directory = File(context.cacheDir, "exports").apply { mkdirs() }
    val uris =
        files.map { file ->
            val target = File(directory, file.name).apply { writeBytes(file.bytes) }
            FileProvider.getUriForFile(context, "${context.packageName}.exports", target)
        }
    val single = uris.size == 1
    val intent =
        Intent(if (single) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType(if (files.all { it.mimeType == files.first().mimeType }) files.first().mimeType else "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (single) {
        intent.putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.clipData =
        ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
    val chooser = Intent.createChooser(intent, context.getString(R.string.export_share_title))
    context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ExportPreview() {
    SheetPreviewFrame { ExportSheetContent(ExportUiState(), {}, {}) }
}

@VytaPhonePreviews
@Composable
private fun ExportCsvBusyPreview() {
    SheetPreviewFrame { ExportSheetContent(ExportUiState(format = ExportFormat.CSV, busy = true), {}, {}) }
}

@VytaPhonePreviews
@Composable
private fun ExportFailedPreview() {
    SheetPreviewFrame { ExportSheetContent(ExportUiState(problem = AccountDataProblem.TRY_AGAIN), {}, {}) }
}
