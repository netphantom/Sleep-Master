package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * The hand-kept orders of [HrvValues] (columns, constructor, list) move
 * together. The @ColumnInfo names themselves are checked by the exported
 * Room schema, which must not change; the order against the core by
 * HrvValuesNativeTest.
 */
class HrvValuesTest {
    @Test
    fun columnsAreTheFieldsInConstructorOrder() {
        val fields = HrvValues::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            .map { "hrv" + it.name.replaceFirstChar(Char::uppercase) }
        assertEquals(HrvValues.COLUMNS, fields)
    }

    @Test
    fun fromListAndAsListAreInverse() {
        val values = List(HrvValues.COLUMNS.size) { it.toDouble() }
        assertEquals(values, HrvValues.fromList(values).asList())
    }
}
