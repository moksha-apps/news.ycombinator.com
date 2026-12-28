package applet

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.max

/** The small pictures on empty, failed and first-open screens. */
enum class Art { DUNES, ARCH, ORBIT, STILL, STRATA, PEAK }

private val inks = listOf(
    listOf(0xfff6ebe0, 0xffeba985, 0xffd8673f, 0xffa0322f, 0xff4e1430),
    listOf(0xfff7f1e6, 0xffecc6a0, 0xffd9a443, 0xff8a3a22, 0xff3b2116),
    listOf(0xfff2d6c4, 0xffe8743a, 0xffb0372f, 0xff6e1b3f, 0xff1c0b1e),
    listOf(0xfffbf7ef, 0xffe4d9c7, 0xffa47f70, 0xff5e1a14, 0xff231a1d),
    listOf(0xff6e1b3f, 0xffb0372f, 0xffe8743a, 0xfff6b27a, 0xff3d1033),
).map { set -> set.map(::Color) }

/** The same words always give the same picture. */
private class Dice(seed: String) {
    private var state: Int
    init {
        var h = -2128831035
        for (c in seed) h = (h xor c.code) * 16777619
        h = (h xor (h ushr 15)) * -2048144789
        state = h xor (h ushr 13)
    }
    fun between(low: Int, high: Int): Float = Math.round(low + next() * (high - low)).toFloat()
    fun pick(count: Int): Int = (next() * count).toInt()
    private fun next(): Double {
        state += 0x6D2B79F5
        var t = (state xor (state ushr 15)) * (1 or state)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
    }
}

@Composable
fun Picture(kind: Art, seed: String, modifier: Modifier = Modifier, tone: Int = 0) {
    // Shapes are chosen once. Drawing them again costs only the fills.
    val marks = remember(kind, seed, tone) { marks(kind, Dice(seed), inks[tone]) }
    Canvas(modifier.clipToBounds()) {
        val grow = max(size.width, size.height) / 200f
        drawRect(Brush.verticalGradient(listOf(inks[tone][0], inks[tone][1])))
        translate((size.width - 200 * grow) / 2, (size.height - 200 * grow) / 2) {
            scale(grow, Offset.Zero) { for (mark in marks) mark() }
        }
    }
}

private fun marks(kind: Art, dice: Dice, p: List<Color>): List<DrawScope.() -> Unit> = buildList {
    fun shape(color: Color, build: Path.() -> Unit) {
        val path = Path().apply(build)
        add { drawPath(path, color) }
    }
    fun dot(color: Color, x: Float, y: Float, r: Float, stroke: Float? = null) =
        add { drawCircle(color, r, Offset(x, y), style = stroke?.let { Stroke(it) } ?: androidx.compose.ui.graphics.drawscope.Fill) }
    fun ground(color: Color, vararg points: Float) = shape(color) {
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
        close()
    }
    when (kind) {
        Art.DUNES -> {
            dot(p[0].copy(alpha = .9f), dice.between(50, 150), dice.between(45, 85), dice.between(16, 30))
            listOf(100f, 124f, 148f, 170f).forEachIndexed { i, y ->
                val lift = dice.between(12, 28)
                shape(p[(i + 1).coerceAtMost(4)]) {
                    moveTo(0f, y)
                    for (n in 0 until 3) quadraticTo(n * 67f + 33, y + if (n % 2 == 1) lift else -lift, (n + 1) * 67f, y + dice.between(-6, 6))
                    lineTo(201f, 200f); lineTo(0f, 200f); close()
                }
            }
        }
        Art.ARCH -> for (i in 0 until 5) shape(p[(i + 2) % 5]) {
            val left = 20f + i * 16
            val radius = 80f - i * 16
            val spring = 100f + i * 6
            moveTo(left, 200f); lineTo(left, spring)
            arcTo(androidx.compose.ui.geometry.Rect(left, spring - radius, left + radius * 2, spring + radius), 180f, 180f, false)
            lineTo(left + radius * 2, 200f); close()
        }
        Art.ORBIT -> {
            val x = dice.between(60, 140)
            val y = dice.between(60, 140)
            listOf(95f, 72f, 50f).forEachIndexed { i, r -> dot(p[i + 1], x, y, r, 3 - i * .5f) }
            dot(p[3], x, y, 26f)
            dot(p[4], x + 50, y - 50, 9f)
        }
        Art.STILL -> {
            add { drawRect(p[2], Offset(0f, 135f), Size(200f, 65f)) }
            shape(p[4]) {
                moveTo(75f, 140f); lineTo(75f, 95f); quadraticTo(75f, 73f, 89f, 67f); lineTo(89f, 48f)
                lineTo(111f, 48f); lineTo(111f, 67f); quadraticTo(125f, 73f, 125f, 95f); lineTo(125f, 140f); close()
            }
            dot(p[3], 148f, 124f, 18f)
        }
        Art.STRATA -> {
            var y = 0f
            while (y < 200) {
                val height = dice.between(10, 34)
                val color = p[dice.pick(5)]
                val top = y
                add { drawRect(color, Offset(0f, top), Size(200f, height + .5f)) }
                y += height
            }
            dot(p[0], 100f, 100f, 38f)
        }
        Art.PEAK -> {
            dot(p[2], dice.between(40, 160), 55f, 18f)
            ground(p[3], 0f, 200f, 60f, 90f, 95f, 140f, 140f, 65f, 200f, 170f, 200f, 200f)
            ground(p[4], 0f, 200f, 40f, 150f, 90f, 185f, 150f, 130f, 200f, 200f)
        }
    }
}
