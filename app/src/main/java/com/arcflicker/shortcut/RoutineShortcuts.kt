package com.arcflicker.shortcut

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.arcflicker.data.ActionType
import com.arcflicker.data.LightColor
import com.arcflicker.data.Routine

/**
 * One app shortcut per routine. Bixby, Samsung Modes and Routines, the side key and the home screen
 * can all open these; opening one runs the routine.
 */
object RoutineShortcuts {
    private const val PREFIX = "routine_"
    private fun id(routineId: String) = PREFIX + routineId

    private fun build(ctx: Context, r: Routine, rank: Int) = ShortcutInfoCompat.Builder(ctx, id(r.id))
        .setShortLabel(r.name.ifBlank { "Routine" }.take(25))
        .setLongLabel(r.name.ifBlank { "Routine" })
        .setIcon(IconCompat.createWithAdaptiveBitmap(icon(r)))
        .setIntent(RunRoutineActivity.intent(ctx, r.id))
        .setRank(rank)
        .build()

    fun canPin(ctx: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)

    /** Asks the launcher to add a home-screen icon; it shows its own confirmation. */
    fun pin(ctx: Context, r: Routine): Boolean =
        canPin(ctx) && ShortcutManagerCompat.requestPinShortcut(ctx, build(ctx, r, 0), null)

    /** Publishes a shortcut for every routine (as many as Android allows) and retires deleted ones. */
    fun sync(ctx: Context, routines: List<Routine>) = runCatching {
        val all = routines.mapIndexed { i, r -> build(ctx, r, i) }
        val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx).coerceAtLeast(4)
        ShortcutManagerCompat.setDynamicShortcuts(ctx, all.take(max))
        ShortcutManagerCompat.updateShortcuts(ctx, all) // renames icons already on the home screen
        val live = routines.map { id(it.id) }.toSet()
        val stale = ShortcutManagerCompat.getShortcuts(ctx, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .map { it.id }.filter { it.startsWith(PREFIX) && it !in live }
        if (stale.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(ctx, stale, "This routine was deleted")
    }

    /** A pie of the routine's colours on a dark tile; off lights show as a dark slice. */
    fun icon(r: Routine, size: Int = 216): Bitmap {
        fun rgb(c: LightColor) = when {
            c.keep -> 0xFFFFD27A.toInt()
            c.r == 0 && c.g == 0 && c.b == 0 -> 0xFFFFF4E0.toInt()
            else -> android.graphics.Color.rgb(c.r, c.g, c.b)
        }
        val colours = r.parts.filter { it.lightIds.isNotEmpty() }.flatMap { p ->
            when (p.action.type) {
                ActionType.OFF -> listOf(0xFF3A3640.toInt())
                ActionType.SOLID -> listOf(rgb(p.action.color))
                ActionType.FADE -> p.action.fade.colors.map(::rgb).ifEmpty { listOf(0xFFFFD27A.toInt()) }
                ActionType.FLICKER -> listOf(rgb(LightColor.ARC))
            }
        }.distinct().take(6).ifEmpty { listOf(0xFF555555.toInt()) }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF1E1B24.toInt())
        // Adaptive icons show only the middle of the image, so stay inside that circle.
        val rad = size * 0.28f
        val oval = RectF(size / 2f - rad, size / 2f - rad, size / 2f + rad, size / 2f + rad)
        val sweep = 360f / colours.size
        colours.forEachIndexed { i, col -> p.color = col; c.drawArc(oval, -90f + i * sweep, sweep, true, p) }
        p.style = Paint.Style.STROKE; p.strokeWidth = size * 0.02f; p.color = 0xFFFFFFFF.toInt()
        c.drawOval(oval, p)
        return bmp
    }
}
