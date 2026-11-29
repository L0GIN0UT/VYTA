package app.vyta.shared.presentation.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import kotlinx.coroutines.launch

/** Actions started from app-level UI (snackbar buttons) that outlive the screen that caused them. */
class AppActionsViewModel(
    private val deleteEntry: DeleteDiaryEntry,
    private val messages: UserMessages,
) : ViewModel() {
    /** "Отменить" on the "entry logged" snackbar: deletes the entry; if that is not possible the user is told. */
    fun undoEntry(entryId: String) {
        viewModelScope.launch {
            if (deleteEntry(entryId) is DomainResult.Failure) messages.post(UserMessage.UndoFailed)
        }
    }
}
