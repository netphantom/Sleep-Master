package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The hand-kept orders of [HrvValues] (columns, constructor, list) move
 * together. The @ColumnInfo names themselves are checked by the exported
 * Room schema, which must not change; the order against the core by
 * HrvValuesNativeTest.
 */
class HrvValuesTest {
    @Test
    fun columnsAreTheFieldsInConstructorOrder() {
        // A data class's toString lists its constructor parameters in order,
        // by name; reflection's getDeclaredFields promises no order at all.
        val params = HrvValues.ZERO.toString()
            .substringAfter('(').substringBeforeLast(')')
            .split(", ")
            .map { "hrv" + it.substringBefore('=').replaceFirstChar(Char::uppercase) }
        assertEquals(HrvValues.COLUMNS, params)
    }

    @Test
    fun fromListAndAsListAreInverse() {
        val values = List(HrvValues.COLUMNS.size) { it.toDouble() }
        assertEquals(values, HrvValues.fromList(values).asList())
    }
}
