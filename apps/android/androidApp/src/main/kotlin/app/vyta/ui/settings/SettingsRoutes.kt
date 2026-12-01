package app.vyta.ui.settings

import kotlinx.serialization.Serializable

/*
 * Routes of the profile's sub-screens ("Флоу v8"). Screens push on top of the profile; the four sheets are dialog
 * destinations that draw their own scrim, like the "Скоро" sheet.
 */

@Serializable
data object EditGoalRoute

@Serializable
data object EditAboutRoute

@Serializable
data object MealsSettingsRoute

@Serializable
data object RemindersRoute

@Serializable
data object AboutAppRoute

@Serializable
data object ProteinSheetRoute

@Serializable
data object WaterSheetRoute

@Serializable
data object ExportSheetRoute

@Serializable
data object DeleteAccountSheetRoute
