package us.projectplanner.android.ui.components

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * [value] with [places] decimals, as Swift's `String(format: "%.1f")` writes it on the iPhone: the exact number, a half
 * going to the even digit (12.25 is "12.2", 12.75 is "12.8"). Java's own "%.1f" makes 12.25 "12.3". Display only.
 */
internal fun swiftDecimals(value: Double, places: Int): String = BigDecimal(value).setScale(places, RoundingMode.HALF_EVEN).toPlainString()
