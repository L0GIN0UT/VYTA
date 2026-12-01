package app.vyta.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VytaColorsTest {
    private fun hex(c: Color): String = "#%06X".format(c.toArgb() and RGB_MASK)

    private fun tokens(c: VytaColors): Map<String, String> =
        mapOf(
            "bg" to hex(c.bg),
            "surf" to hex(c.surf),
            "surf2" to hex(c.surf2),
            "ink" to hex(c.ink),
            "sec" to hex(c.sec),
            "line" to hex(c.line),
            "emptyLine" to hex(c.emptyLine),
            "track" to hex(c.track),
            "accent" to hex(c.accent),
            "accentText" to hex(c.accentText),
            "accentSoft" to hex(c.accentSoft),
            "onAccent" to hex(c.onAccent),
            "hatch" to hex(c.hatch),
            "macro" to hex(c.macro),
            "dockLine" to hex(c.dockLine),
            "error" to hex(c.error),
            "snackBg" to hex(c.snackBg),
            "snackText" to hex(c.snackText),
            "snackAction" to hex(c.snackAction),
        )

    // Values copied from the approved mockups (flow v6, F2_DiaryConfirmed / F2_DiaryOver token objects).
    @Test
    fun lightTokensMatchMockups() {
        val expected =
            mapOf(
                "bg" to "#F0F2EF",
                "surf" to "#FFFFFF",
                "surf2" to "#EEF0EE",
                "ink" to "#15181A",
                "sec" to "#5E646A",
                "line" to "#7E858B",
                "emptyLine" to "#CFD5D1",
                "track" to "#DCE1DE",
                "accent" to "#0E7C74",
                "accentText" to "#0B706A",
                "accentSoft" to "#DDEFEC",
                "onAccent" to "#FFFFFF",
                "hatch" to "#6E757B",
                "macro" to "#3A4045",
                "dockLine" to "#D5DAD7",
                "error" to "#B3261E",
                "snackBg" to "#262B2F",
                "snackText" to "#F4F6F5",
                "snackAction" to "#7FE0D4",
            )
        assertEquals(expected, tokens(VytaLightColors))
    }

    @Test
    fun darkTokensMatchMockups() {
        val expected =
            mapOf(
                "bg" to "#0F1113",
                "surf" to "#1A1D20",
                "surf2" to "#24282C",
                "ink" to "#ECEEEF",
                "sec" to "#A3AAB0",
                "line" to "#6A737A",
                "emptyLine" to "#343A3F",
                "track" to "#33393E",
                "accent" to "#4FD1C1",
                "accentText" to "#4FD1C1",
                "accentSoft" to "#173734",
                "onAccent" to "#06201D",
                "hatch" to "#7D848C",
                "macro" to "#C9CED2",
                "dockLine" to "#3A4045",
                "error" to "#F2B8B5",
                "snackBg" to "#ECEEEF",
                "snackText" to "#15181A",
                "snackAction" to "#0B706A",
            )
        assertEquals(expected, tokens(VytaDarkColors))
    }

    // The chart roles are token aliases, so a recolour of a token cannot silently detach a chart mark from the theme.
    @Test
    fun chartRolesAreTheDocumentedTokens() {
        listOf(VytaLightColors, VytaDarkColors).forEach { c ->
            val chart = c.chart
            assertEquals(c.line, chart.weighIn)
            assertEquals(c.accent, chart.trend)
            assertEquals(c.sec, chart.target)
            assertEquals(c.ink, chart.norm)
            assertEquals(c.accent, chart.bar)
            assertEquals(c.accent, chart.barOutline)
            assertEquals(c.accentSoft, chart.todayFill)
            assertEquals(c.emptyLine, chart.grid)
            assertEquals(c.surf, chart.halo)
            assertEquals(c.sec, chart.label)
        }
    }

    // Roles whose brand value equals the M3 baseline by coincidence must equal the intended brand token.
    @Test
    fun lightSchemeOverridesEveryMaterialDefault() {
        val c = VytaLightColors
        assertNoDefaults(
            ours = c.toMaterialScheme(),
            default = lightColorScheme(),
            coincident =
                mapOf(
                    "Scrim" to Color.Black,
                    "Error" to c.error,
                    "OnError" to c.surf,
                    "OnPrimary" to c.onAccent,
                    "OnSecondary" to c.onAccent,
                    "OnTertiary" to c.onAccent,
                    "SurfaceContainerLowest" to c.surf,
                ),
        )
    }

    @Test
    fun darkSchemeOverridesEveryMaterialDefault() {
        val c = VytaDarkColors
        assertNoDefaults(
            ours = c.toMaterialScheme(),
            default = darkColorScheme(),
            coincident = mapOf("Scrim" to Color.Black, "Error" to c.error),
        )
    }

    private fun assertNoDefaults(
        ours: ColorScheme,
        default: ColorScheme,
        coincident: Map<String, Color>,
    ) {
        val getters =
            ColorScheme::class.java.methods.filter {
                it.parameterCount == 0 && it.returnType == java.lang.Long.TYPE && it.name.startsWith("get")
            }
        assertTrue(getters.size > MIN_ROLES, "Reflection found only ${getters.size} color roles")
        val leftovers = mutableListOf<String>()
        val wrongCoincident = mutableListOf<String>()
        getters.forEach { getter ->
            val role = getter.name.removePrefix("get").substringBefore('-')
            val mine = getter.invoke(ours) as Long
            when {
                role in coincident -> {
                    if (mine != coincident.getValue(role).value.toLong()) wrongCoincident += role
                }

                role !in UNUSED_ROLES && mine == getter.invoke(default) -> {
                    leftovers += role
                }
            }
        }
        assertTrue(leftovers.isEmpty(), "Roles still on the M3 default palette: $leftovers")
        assertTrue(wrongCoincident.isEmpty(), "Coincident roles not equal to their brand token: $wrongCoincident")
        assertTrue(
            coincident.keys.all { key -> getters.any { it.name.removePrefix("get").substringBefore('-') == key } },
            "Unknown role in the coincident map",
        )
    }

    private companion object {
        const val RGB_MASK = 0xFFFFFF
        const val MIN_ROLES = 30

        // Fixed roles are unused by the app and keep M3 defaults.
        val UNUSED_ROLES =
            setOf(
                "PrimaryFixed",
                "PrimaryFixedDim",
                "OnPrimaryFixed",
                "OnPrimaryFixedVariant",
                "SecondaryFixed",
                "SecondaryFixedDim",
                "OnSecondaryFixed",
                "OnSecondaryFixedVariant",
                "TertiaryFixed",
                "TertiaryFixedDim",
                "OnTertiaryFixed",
                "OnTertiaryFixedVariant",
            )
    }
}
