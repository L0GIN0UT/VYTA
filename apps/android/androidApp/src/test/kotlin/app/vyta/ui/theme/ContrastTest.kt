package app.vyta.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContrastTest {
    private data class Case(
        val name: String,
        val fg: Color,
        val bg: Color,
    )

    private fun textCases(c: VytaColors): List<Case> =
        listOf(
            Case("ink/bg", c.ink, c.bg),
            Case("ink/surf", c.ink, c.surf),
            Case("ink/surf2", c.ink, c.surf2),
            Case("ink/accentSoft", c.ink, c.accentSoft),
            Case("sec/bg", c.sec, c.bg),
            Case("sec/surf", c.sec, c.surf),
            Case("sec/surf2", c.sec, c.surf2),
            Case("macro/surf", c.macro, c.surf),
            Case("accentText/bg", c.accentText, c.bg),
            Case("accentText/surf", c.accentText, c.surf),
            Case("accentText/surf2", c.accentText, c.surf2),
            Case("accentText/accentSoft", c.accentText, c.accentSoft),
            Case("onAccent/accent", c.onAccent, c.accent),
            Case("error/surf", c.error, c.surf),
            Case("error/bg", c.error, c.bg),
            Case("sec/track", c.sec, c.track),
            Case("sec/accentSoft", c.sec, c.accentSoft),
            Case("snackText/snackBg", c.snackText, c.snackBg),
            Case("snackAction/snackBg", c.snackAction, c.snackBg),
        )

    private fun graphicCases(c: VytaColors): List<Case> =
        listOf(
            Case("line/surf", c.line, c.surf),
            Case("line/bg", c.line, c.bg),
            Case("hatch/track", c.hatch, c.track),
            Case("hatch/surf", c.hatch, c.surf),
            Case("accent/track", c.accent, c.track),
            Case("accent/surf", c.accent, c.surf),
            Case("macro/track", c.macro, c.track),
            Case("line/surf2", c.line, c.surf2),
            Case("hatch/bg", c.hatch, c.bg),
        )

    @Test
    fun ratioOfBlackOnWhiteIs21() {
        assertEquals(21.0, contrastRatio(Color.Black, Color.White), 0.01)
    }

    @Test
    fun ratioIsSymmetricAndOneForIdentical() {
        val a = Color(0xFF0E7C74)
        val b = Color(0xFFF0F2EF)
        assertEquals(contrastRatio(a, b), contrastRatio(b, a), 1e-9)
        assertEquals(1.0, contrastRatio(a, a), 1e-9)
    }

    @Test
    fun lightTextPairsMeetAa() = assertAll(textCases(VytaLightColors), MIN_TEXT_CONTRAST)

    @Test
    fun darkTextPairsMeetAa() = assertAll(textCases(VytaDarkColors), MIN_TEXT_CONTRAST)

    @Test
    fun lightGraphicPairsMeetNonTextContrast() = assertAll(graphicCases(VytaLightColors), MIN_GRAPHIC_CONTRAST)

    @Test
    fun darkGraphicPairsMeetNonTextContrast() = assertAll(graphicCases(VytaDarkColors), MIN_GRAPHIC_CONTRAST)

    @Test
    fun errorContainerRolesMeetAa() {
        val failures =
            listOf(VytaLightColors, VytaDarkColors)
                .flatMap { c ->
                    val scheme = c.toMaterialScheme()
                    listOf(
                        Case("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
                        Case(
                            "onSecondaryContainer/secondaryContainer",
                            scheme.onSecondaryContainer,
                            scheme.secondaryContainer,
                        ),
                        Case("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
                    )
                }.filter { contrastRatio(it.fg, it.bg) < MIN_TEXT_CONTRAST }
                .map { it.name }
        assertTrue(failures.isEmpty(), "Below $MIN_TEXT_CONTRAST:1 -> $failures")
    }

    private fun assertAll(cases: List<Case>, min: Double) {
        val failures =
            cases
                .filter { contrastRatio(it.fg, it.bg) < min }
                .map { "${it.name}=${contrastRatio(it.fg, it.bg)}" }
        assertTrue(failures.isEmpty(), "Below $min:1 -> $failures")
    }
}
