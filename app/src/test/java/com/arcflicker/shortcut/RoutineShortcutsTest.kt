package com.arcflicker.shortcut

import android.content.Context
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.arcflicker.data.Routine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoutineShortcutsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val xmas = Routine("x", "Christmas lights", emptyList())
    private val off = Routine("o", "All off", emptyList())

    @Test fun findsByName() {
        val list = listOf(off, xmas, Routine("c2", "Christmas", emptyList()))
        assertEquals("c2", RunRoutineActivity.findByName(list, " christmas ")?.id) // exact beats prefix
        assertEquals("o", RunRoutineActivity.findByName(list, "ALL OFF")?.id)
        assertEquals("x", RunRoutineActivity.findByName(listOf(off, xmas), "christmas")?.id) // prefix
        assertNull(RunRoutineActivity.findByName(list, "porch"))
    }

    @Test fun publishesOnePerRoutine() {
        RoutineShortcuts.sync(ctx, listOf(xmas, off)).getOrThrow()
        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(ctx)
        assertEquals(listOf("Christmas lights", "All off"), shortcuts.sortedBy { it.rank }.map { it.shortLabel.toString() })
        RoutineShortcuts.sync(ctx, listOf(off)).getOrThrow()
        assertEquals(listOf("routine_o"), ShortcutManagerCompat.getDynamicShortcuts(ctx).map { it.id })
    }
}
