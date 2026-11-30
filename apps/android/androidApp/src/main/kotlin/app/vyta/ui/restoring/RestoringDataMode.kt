package app.vyta.ui.restoring

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.vyta.R
import app.vyta.shared.presentation.app.AppDestination

/** What the screen shows; derived from the routing state and connectivity by [toMode]. */
enum class RestoringDataMode {
    /** The first pull is running; nothing to choose yet. */
    Loading,

    /** It takes long: going on without the server is offered. */
    Slow,

    /** The run failed and the phone has no connection. */
    Offline,

    /** The run failed while the phone is online (server unreachable or refused). */
    Failed,

    /** "Retry" was pressed: the content is the loading one, the dock of the failed state stays, its button is busy. */
    Retrying,
}

/** A failure reads as "no connection" only when the phone really is offline; a long wait is "slow". */
fun AppDestination.RestoringData.toMode(online: Boolean): RestoringDataMode =
    when {
        retrying -> RestoringDataMode.Retrying
        failed && !online -> RestoringDataMode.Offline
        failed -> RestoringDataMode.Failed
        canContinue -> RestoringDataMode.Slow
        else -> RestoringDataMode.Loading
    }

/** The loading look (progress bar, soft badge): the wait itself, or a retry in progress. */
internal fun RestoringDataMode.showsProgress(): Boolean =
    this == RestoringDataMode.Loading || this == RestoringDataMode.Slow || this == RestoringDataMode.Retrying

object RestoringDataTags {
    const val SCREEN = "restoring_screen"
    const val RETRY = "restoring_retry"
    const val CONTINUE = "restoring_continue"
}

@StringRes
internal fun RestoringDataMode.title(): Int =
    when (this) {
        RestoringDataMode.Loading, RestoringDataMode.Slow, RestoringDataMode.Retrying -> {
            R.string.restoring_title_loading
        }

        RestoringDataMode.Offline -> {
            R.string.restoring_title_offline
        }

        RestoringDataMode.Failed -> {
            R.string.restoring_title_failed
        }
    }

@StringRes
internal fun RestoringDataMode.body(): Int =
    when (this) {
        RestoringDataMode.Loading, RestoringDataMode.Retrying -> R.string.restoring_body_loading
        RestoringDataMode.Slow -> R.string.restoring_body_slow
        RestoringDataMode.Offline, RestoringDataMode.Failed -> R.string.restoring_body_lost
    }

@DrawableRes
internal fun RestoringDataMode.icon(): Int =
    when (this) {
        RestoringDataMode.Loading, RestoringDataMode.Slow, RestoringDataMode.Retrying -> {
            R.drawable.ic_ph_cloud_arrow_down
        }

        RestoringDataMode.Offline -> {
            R.drawable.ic_ph_wifi_slash
        }

        RestoringDataMode.Failed -> {
            R.drawable.ic_ph_warning_circle
        }
    }
