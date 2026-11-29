package app.vyta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import app.vyta.R
import app.vyta.shared.format.NumberFormat

/** "1 730 килокалорий": units spelled out and declined for screen readers (never "ккал"). */
@Composable
fun spokenKcal(amount: Int): String = pluralStringResource(R.plurals.spoken_kcal, amount, NumberFormat.integer(amount))

/** "около 490 килокалорий": the genitive form for "около" and "по". */
@Composable
fun spokenKcalGenitive(amount: Int): String =
    pluralStringResource(R.plurals.spoken_kcal_genitive, amount, NumberFormat.integer(amount))

/** "141 грамма" after "из": genitive form for plan amounts. */
@Composable
fun spokenGramsOf(amount: Int): String =
    pluralStringResource(R.plurals.spoken_grams_of, amount, NumberFormat.integer(amount))
