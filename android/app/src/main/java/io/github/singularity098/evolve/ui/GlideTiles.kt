package io.github.singularity098.evolve.ui

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Which rods of a body each piece of its picture has to look at. A figure has some forty, but any
// small tile of the picture sees only a few, and many tiles none: finding out first makes the glass
// (GlideGlass.kt) several times less work to draw. No Android here, only the maths.

/** The most rods one tile can have, more than any glide needs. */
internal const val TILE_RODS = 40

/** Rows of tiles down a picture; they're square. */
private const val ROWS = 6

/** How near a rod must come to a tile to matter to it by itself, in centimetres. */
private const val EDGE = 1f

/** The chair's seat, a box: its middle, and the ball round it. */
internal val SEAT = Vec(0f, -14.6f, 6f)
private const val SEAT_BALL = 26f

/** A piece of the picture, in its pixels, and what's in it, as the shader takes it. */
internal class GlassTile {
    var x = 0
    var y = 0
    var width = 0
    var height = 0

    /**
     * [rods] of them, four numbers each, as the eye sees them (x right, y up, z towards it): in [a]
     * one end and the radius there; in [b] the way to the other end, and 1 over its length squared;
     * in [c] how much wider that end is, the blend, 1 for the first of a group, and the part (with
     * up to 0.4 more for how much of it the nerve serves).
     */
    var rods = 0
    val a = FloatArray(TILE_RODS * 4)
    val b = FloatArray(TILE_RODS * 4)
    val c = FloatArray(TILE_RODS * 4)
    var seat = false

    /** From where to where there's anything, towards the eye. */
    var front = 0f
    var back = 0f

    /** The pieces of the nerve whose glow reaches it: from one point to another. */
    var nerveFrom = 0
    var nerveTo = 0
}

/** Goes through the tiles of a picture that have something in them. One is kept for all of a renderer's pictures. */
internal class GlassTiles {
    private val tile = GlassTile()
    private var ends = FloatArray(0)
    private var far = FloatArray(0)
    private var needed = BooleanArray(0)

    /**
     * Calls [draw] for each tile of a [w] x [h] picture of [body] that isn't empty, always with the
     * same [GlassTile]. [nerve] is its points as the eye sees them (x, y in centimetres, then 1 if
     * it goes on to the next point or 0 where a branch ends), and [glow] how far from it the light reaches.
     */
    fun each(body: GlideBody, camera: GlideCamera, w: Int, h: Int, nerve: FloatArray, glow: Float, draw: (GlassTile) -> Unit) {
        val rods = body.groups.flatten()
        val n = rods.size
        if (far.size < n) {
            ends = FloatArray(n * 6)
            far = FloatArray(n)
            needed = BooleanArray(n)
        }
        rods.forEachIndexed { i, r ->
            see(r.a, camera, i * 6)
            see(r.b, camera, i * 6 + 3)
        }
        val seat = SEAT - camera.centre
        val seatX = seat dot camera.right
        val seatY = seat dot camera.up
        val seatZ = seat dot camera.toEye

        val cell = ceil(h / ROWS.toFloat()).toInt()
        val pixel = 2 * camera.half / h
        for (y in 0 until h step cell) for (x in 0 until w step cell) {
            tile.x = x
            tile.y = y
            tile.width = min(cell, w - x)
            tile.height = min(cell, h - y)
            val cx = (x + tile.width / 2f - w / 2f) * pixel
            val cy = (h / 2f - y - tile.height / 2f) * pixel
            val corner = sqrt(tile.width.toFloat() * tile.width + tile.height.toFloat() * tile.height) / 2 * pixel

            // At least how far each rod is from every line of sight in the tile.
            for (i in 0 until n) {
                val e = i * 6
                far[i] = away(cx, cy, ends[e], ends[e + 1], ends[e + 3], ends[e + 4]) - max(rods[i].ra, rods[i].rb) - corner
                needed[i] = far[i] <= EDGE
            }
            // Two that melt together matter a little further out, where they bulge.
            var first = 0
            for (g in body.groups) {
                for (i in first until first + g.size) {
                    val reach = 1.5f * rods[i].blend + EDGE
                    if (far[i] > reach) continue
                    for (j in first until i) if (far[j] <= reach) {
                        needed[i] = true
                        needed[j] = true
                    }
                }
                first += g.size
            }

            tile.rods = 0
            tile.front = -1000f
            tile.back = 1000f
            first = 0
            for (g in body.groups) {
                var start = true
                for (i in first until first + g.size) if (needed[i]) {
                    add(rods[i], i * 6, start)
                    start = false
                }
                first += g.size
            }
            tile.seat = body.seated && away(cx, cy, seatX, seatY, seatX, seatY) < SEAT_BALL + corner
            if (tile.seat) {
                tile.front = max(tile.front, seatZ + SEAT_BALL)
                tile.back = min(tile.back, seatZ - SEAT_BALL)
            }
            tile.nerveFrom = Int.MAX_VALUE
            tile.nerveTo = 0
            for (i in 0 until nerve.size / 3 - 1) {
                val e = i * 3
                if (nerve[e + 2] > 0f && away(cx, cy, nerve[e], nerve[e + 1], nerve[e + 3], nerve[e + 4]) < glow + corner) {
                    tile.nerveFrom = min(tile.nerveFrom, i)
                    tile.nerveTo = i + 1
                }
            }
            if (tile.nerveTo == 0) tile.nerveFrom = 0
            if (tile.rods > 0 || tile.seat || tile.nerveTo > 0) draw(tile)
        }
    }

    private fun see(p: Vec, camera: GlideCamera, at: Int) {
        val d = p - camera.centre
        ends[at] = d dot camera.right
        ends[at + 1] = d dot camera.up
        ends[at + 2] = d dot camera.toEye
    }

    private fun add(r: Rod, e: Int, start: Boolean) {
        check(tile.rods < TILE_RODS) { "too many rods in a tile" }
        val at = tile.rods++ * 4
        val dx = ends[e + 3] - ends[e]
        val dy = ends[e + 4] - ends[e + 1]
        val dz = ends[e + 5] - ends[e + 2]
        tile.a[at] = ends[e]
        tile.a[at + 1] = ends[e + 1]
        tile.a[at + 2] = ends[e + 2]
        tile.a[at + 3] = r.ra
        tile.b[at] = dx
        tile.b[at + 1] = dy
        tile.b[at + 2] = dz
        tile.b[at + 3] = 1 / max(dx * dx + dy * dy + dz * dz, 1e-4f)
        tile.c[at] = r.rb - r.ra
        tile.c[at + 1] = r.blend
        tile.c[at + 2] = if (start) 1f else 0f
        tile.c[at + 3] = r.part.ordinal + 0.4f * r.served
        // With room for the bulge where rods melt together.
        val room = max(r.ra, r.rb) + r.blend / 2 + EDGE
        tile.front = max(tile.front, max(ends[e + 2], ends[e + 5]) + room)
        tile.back = min(tile.back, min(ends[e + 2], ends[e + 5]) - room)
    }

    /** How far (x, y) is from the line between two points, all on the picture. */
    private fun away(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val s = (((x - ax) * dx + (y - ay) * dy) / max(dx * dx + dy * dy, 1e-6f)).coerceIn(0f, 1f)
        val ox = x - ax - dx * s
        val oy = y - ay - dy * s
        return sqrt(ox * ox + oy * oy)
    }
}
