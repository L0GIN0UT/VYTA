package app.vyta.shared.sync

import android.util.Log

private const val TAG = "VytaSync"

object AndroidSyncLogger : SyncLogger {
    override fun warn(message: String) {
        Log.w(TAG, message)
    }
}
