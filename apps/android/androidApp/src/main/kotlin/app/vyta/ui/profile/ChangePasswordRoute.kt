package app.vyta.ui.profile

import kotlinx.serialization.Serializable

/**
 * The change-password flow (form, code, new password) is one pushed screen whose steps live in its ViewModel, so
 * the profile feature needs a single route. Kept here, next to its screen, instead of in the shared route file.
 */
@Serializable
data object ChangePasswordRoute
