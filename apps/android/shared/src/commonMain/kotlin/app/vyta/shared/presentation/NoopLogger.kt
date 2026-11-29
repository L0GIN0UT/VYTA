package app.vyta.shared.presentation

import app.vyta.shared.sync.SyncLogger

/** Default logger of view models built without one (tests); production wires the platform logger. */
object NoopLogger : SyncLogger {
    override fun warn(message: String) = Unit
}
