package io.github.singularity098.evolve.ui

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.max

// The nerve glides' body, drawn as glass with OpenGL, or in outline on a phone that can't.

/** Where the standing figures, cut off below the waist, start to fade (a share of the height). */
private const val FADE_FROM = 0.74f

/** The width for its height the views were framed for; a narrower one sees from further away. */
private const val FRAMED = 300f / 190f

/** Points along the nerve and all its branches, and how many its glow is drawn by. */
private const val NERVE_POINTS = 88
private const val BRANCH_POINTS = 30
private const val GLOW_POINTS = 60

/** How far the nerve's glow reaches to each side, in widths of its line. */
private const val GLOW_REACH = 4.5f

/** How many pixels a centimetre is on a canvas of [size] seen by this camera, and where [p] falls on it. */
internal fun GlideCamera.scale(size: Size) = size.height / (2 * half)

internal fun GlideCamera.place(p: Vec, size: Size): Offset {
    val s = scale(size)
    val d = p - centre
    return Offset(size.width / 2 + (d dot right) * s, size.height / 2 - (d dot up) * s)
}

/**
 * A moment of a glide, ready to show: the body in [glass], with the nerve's glow in it, or null to
 * draw it in outline. [nerves] is each branch's points on the canvas (x, y, x, y …).
 */
internal class GlideFrame(val t: Float, val body: GlideBody, val camera: GlideCamera, val nerves: List<FloatArray>, val glass: ImageBitmap?)

/** The pictures one figure is drawn into, in turn, so the one on screen is never the one being drawn. */
internal class GlassPictures {
    private val all = arrayOfNulls<Bitmap>(3)
    private var last = 0

    fun next(w: Int, h: Int): Bitmap {
        last = (last + 1) % all.size
        return all[last]?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { all[last] = it }
    }
}

/** The renderer for the figures on a screen, for as long as the screen is there. */
@Composable
internal fun rememberGlassRenderer(): GlassRenderer {
    val renderer = remember { GlassRenderer() }
    DisposableEffect(renderer) { onDispose { renderer.close() } }
    return renderer
}

/**
 * How often the glass is drawn: sixty times a second, or thirty where that would take too much of
 * the phone's time. Always at the screen's own resolution: drawn any coarser it looks blurry (owner,
 * 2026-12-25). Remembered while the app runs.
 */
internal object GlassPace {
    /** What drawing may take out of a sixtieth of a second, and how many pictures to judge by. */
    private const val BUDGET_MS = 12f
    private const val JUDGED = 10

    /** At least this long from one picture to the next: sixty a second, or thirty. */
    @Volatile var gapMs = 15L
        private set

    private var total = 0f
    private var count = 0

    /** A screen has opened: the first pictures are slow whatever the phone, so they don't count. */
    fun opened() = again(-5)

    /** The pictures of one moment took [ms] to draw. */
    fun drew(ms: Float) {
        if (count++ < 0) return
        total += ms
        if (count < JUDGED) return
        val mean = total / count
        if (mean > BUDGET_MS) gapMs = 30L else if (mean < BUDGET_MS / 2) gapMs = 15L
        again(0)
    }

    private fun again(from: Int) {
        count = from
        total = 0f
    }
}

/**
 * Draws bodies of glass off screen, on a thread of its own, so the rest of the app never waits for
 * one: a slow phone shows fewer frames of the figure, nothing else.
 */
internal class GlassRenderer {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "glass") }.asCoroutineDispatcher()

    /** How many figures are on screen, sharing the time there is. */
    @Volatile var showing = 0

    // These only touched on the thread.
    private var gl: GlassGl? = null
    private var broken = false

    init {
        thread.executor.execute { GlassPace.opened() }
    }

    /** Glide [id] (its hand or foot from [close] by, if so) at [t] seconds on a canvas of [w] x [h] pixels, the nerve's line [line] of them wide. */
    suspend fun draw(id: String, close: Boolean, t: Float, look: Look, w: Int, h: Int, line: Float, into: GlassPictures): GlideFrame =
        withContext(thread) {
            val back = max(1f, FRAMED * h / w)
            val whole = glideBody(id, t)
            val body = if (close) glideClose(id, whole) else whole
            val camera = if (close) closeCamera(id, whole, t, back) else glideCamera(id, t, back)
            val size = Size(w.toFloat(), h.toFloat())
            val nerves = body.nerves.map { n ->
                val points = evenly(n.points, if (body.nerves.size == 1) NERVE_POINTS else BRANCH_POINTS)
                FloatArray(points.size * 2).also {
                    points.forEachIndexed { i, p ->
                        val at = camera.place(p, size)
                        it[i * 2] = at.x
                        it[i * 2 + 1] = at.y
                    }
                }
            }
            GlideFrame(t, body, camera, nerves, glass(body, camera, look, w, h, line / camera.scale(size), into))
        }

    /** The body and the glow round the nerve, whose line is [line] centimetres wide, or null if this phone can't. */
    private fun glass(body: GlideBody, camera: GlideCamera, look: Look, w: Int, h: Int, line: Float, into: GlassPictures): ImageBitmap? {
        if (broken) return null
        val glow = nerveGlow(body, camera)
        // The system can take the graphics context away: once more with a new one before giving up.
        repeat(2) {
            try {
                val g = gl ?: GlassGl().also { gl = it }
                val from = System.nanoTime()
                val picture = g.draw(body, camera, glow, line, look, into.next(w, h)).asImageBitmap()
                GlassPace.drew((System.nanoTime() - from) / 1e6f * max(1, showing))
                return picture
            } catch (e: IllegalStateException) {
                Log.w("evolve", "the glass figure couldn't be drawn", e)
                gl?.close()
                gl = null
            }
        }
        broken = true
        return null
    }

    fun close() {
        thread.executor.execute {
            gl?.close()
            gl = null
        }
        thread.close()
    }
}

/** The nerve and its branches as the shader and [GlassTiles] take them: x, y, and 1 if it goes on to the next point. */
internal fun nerveGlow(body: GlideBody, camera: GlideCamera): FloatArray {
    val each = (GLOW_POINTS / body.nerves.size).coerceAtMost(30)
    val glow = FloatArray(GLOW_POINTS * 3)
    var at = 0
    for (n in body.nerves) evenly(n.points, each).forEachIndexed { i, p ->
        val d = p - camera.centre
        glow[at++] = d dot camera.right
        glow[at++] = d dot camera.up
        glow[at++] = if (i < each - 1) 1f else 0f
    }
    return glow
}

/** An OpenGL ES 3 context with nothing on screen, and the shader that draws the glass. */
private class GlassGl {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val shader: GlassShader
    private val tiles = GlassTiles()
    private val target = IntArray(2)
    private var width = 0
    private var height = 0
    private var pixels: ByteBuffer = ByteBuffer.allocate(0)

    init {
        check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "no display" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val found = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES 3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) && found[0] > 0) { "no OpenGL ES 3" }
        // Where the phone can, the graphics chip does the app's own drawing before this.
        val yields = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty().contains("EGL_IMG_context_priority")
        val priority = if (yields) intArrayOf(0x3100 /* priority */, 0x3103 /* low */) else intArrayOf()
        val version = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, *priority, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, version, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no context" }
        val tiny = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        surface = EGL14.eglCreatePbufferSurface(display, configs[0], tiny, 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "context not current" }
        GLES30.glGenFramebuffers(1, target, 0)
        GLES30.glGenRenderbuffers(1, target, 1)
        shader = GlassShader()
    }

    fun draw(body: GlideBody, camera: GlideCamera, glow: FloatArray, line: Float, look: Look, into: Bitmap): Bitmap {
        val w = into.width
        val h = into.height
        if (w != width || h != height) {
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, target[1])
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, w, h)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target[0])
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, target[1])
            check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "nothing to draw on" }
            width = w
            height = h
            if (pixels.capacity() < w * h * 4) pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        }
        GLES30.glViewport(0, 0, w, h)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        shader.begin(body, camera, glow, line, look, w, h)
        var row = 0
        tiles.each(body, camera, w, h, glow, line * GLOW_REACH + 0.5f) { tile ->
            // Handed over a couple of rows at a time, so the app's own drawing can come between.
            if (tile.y >= row + 2 * tile.height) {
                GLES30.glFlush()
                row = tile.y
            }
            shader.draw(tile)
        }
        pixels.clear()
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR && EGL14.eglGetError() == EGL14.EGL_SUCCESS) { "OpenGL error $error" }
        pixels.rewind()
        into.copyPixelsFromBuffer(pixels)
        return into
    }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

/**
 * The body as glass, bright where it turns away from the eye, with the nerve's glow in it. Each
 * pixel follows a line of sight until it meets the body, whose rods melt into one another where they
 * join. Drawn a [GlassTile] at a time, each with only the rods it needs.
 */
private class GlassShader {
    private val program = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        GLES30.glAttachShader(program, compiled(GLES30.GL_VERTEX_SHADER, WHOLE_PICTURE))
        GLES30.glAttachShader(program, compiled(GLES30.GL_FRAGMENT_SHADER, GLASS))
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "the glass didn't link: " + GLES30.glGetProgramInfoLog(program) }
    }

    private fun compiled(type: Int, source: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, source)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "the glass didn't compile: " + GLES30.glGetShaderInfoLog(s) }
        return s
    }

    /** What's the same for the whole picture. */
    fun begin(body: GlideBody, camera: GlideCamera, glow: FloatArray, line: Float, look: Look, w: Int, h: Int) {
        GLES30.glUseProgram(program)
        GLES30.glUniform2f(place("size"), w.toFloat(), h.toFloat())
        GLES30.glUniform1f(place("halfHeight"), camera.half)
        GLES30.glUniform1f(place("fades"), if (body.fades) 1f else 0f)
        GLES30.glUniform3fv(place("nerve"), GLOW_POINTS, glow, 0)
        GLES30.glUniform1f(place("line"), line)
        set("right", camera.right)
        set("up", camera.up)
        set("toEye", camera.toEye)
        set("toSeat", camera.centre - SEAT)
        set("paintA", look.paintA)
        set("paintB", look.paintB)
        set("paintC", look.paintC)
    }

    fun draw(tile: GlassTile) {
        GLES30.glScissor(tile.x, tile.y, tile.width, tile.height)
        GLES30.glUniform1i(place("rods"), tile.rods)
        if (tile.rods > 0) {
            GLES30.glUniform4fv(place("rodA"), tile.rods, tile.a, 0)
            GLES30.glUniform4fv(place("rodB"), tile.rods, tile.b, 0)
            GLES30.glUniform4fv(place("rodC"), tile.rods, tile.c, 0)
        }
        GLES30.glUniform1i(place("seated"), if (tile.seat) 1 else 0)
        GLES30.glUniform2f(place("depth"), tile.front, tile.back)
        GLES30.glUniform2i(place("lit"), tile.nerveFrom, tile.nerveTo)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun place(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }
    private fun set(name: String, v: Vec) = GLES30.glUniform3f(place(name), v.x, v.y, v.z)
    private fun set(name: String, c: Color) = GLES30.glUniform3f(place(name), c.red, c.green, c.blue)

    private companion object {
        /** One triangle that covers the whole picture; the scissor keeps to the tile. */
        const val WHOLE_PICTURE = """#version 300 es
            void main() {
                gl_Position = vec4(vec2((gl_VertexID << 1) & 2, gl_VertexID & 2) * 2.0 - 1.0, 0.0, 1.0);
            }"""

        /**
         * All as the eye sees it: x right, y up, z towards it, in centimetres. [GlassTile] says what's
         * in the rods. Every index is kept inside its array, even where a loop never leaves it: a
         * renderer can look things up for pixels that are already done, and one crashed doing so.
         */
        const val GLASS = """#version 300 es
            precision highp float;
            precision highp int;
            uniform vec4 rodA[$TILE_RODS], rodB[$TILE_RODS], rodC[$TILE_RODS];
            uniform vec3 nerve[$GLOW_POINTS];
            uniform int rods;
            uniform bool seated;
            uniform vec2 depth, size;
            uniform ivec2 lit;
            uniform float halfHeight, line, fades;
            uniform vec3 right, up, toEye, toSeat, paintA, paintB, paintC;
            out vec4 shown;

            int at(int i) { return clamp(i, 0, ${TILE_RODS - 1}); }
            float rod(int i, vec3 p) {
                vec3 v = p - rodA[i].xyz;
                float h = clamp(dot(v, rodB[i].xyz) * rodB[i].w, 0.0, 1.0);
                return length(v - rodB[i].xyz * h) - rodA[i].w - rodC[i].x * h;
            }
            float seat(vec3 p) {
                vec3 d = abs(toSeat + right * p.x + up * p.y + toEye * p.z) - vec3(16.0, 0.4, 18.0);
                return length(max(d, 0.0)) + min(max(d.x, max(d.y, d.z)), 0.0) - 1.5;
            }
            float body(vec3 p) {
                float d = 10000.0, group = 10000.0;
                for (int n = 0; n < rods; n++) {
                    int i = at(n);
                    if (rodC[i].z > 0.5) { d = min(d, group); group = 10000.0; }
                    float e = rod(i, p), k = rodC[i].y, h = max(k - abs(group - e), 0.0) / k;
                    group = min(group, e) - h * h * k * 0.25;
                }
                d = min(d, group);
                return seated ? min(d, seat(p)) : d;
            }
            vec4 glass(vec2 q, float pixel) {
                float fade = 1.0 - fades * clamp((gl_FragCoord.y / size.y - $FADE_FROM) / (1.0 - $FADE_FROM), 0.0, 1.0);
                if (fade <= 0.0 || (rods == 0 && !seated)) return vec4(0.0);
                float z = depth.x, best = 10000.0, bestAt = z, close = max(0.03, pixel * 0.15);
                bool hit = false;
                for (int i = 0; i < 64; i++) {
                    float d = body(vec3(q, z));
                    if (d < best) { best = d; bestAt = z; }
                    if (d < close) { hit = true; break; }
                    z -= d * 0.92;
                    if (z < depth.y) break;
                }
                // A near miss covers part of the pixel, which keeps the edges smooth.
                float cover = hit ? 1.0 : clamp(1.0 - best / pixel, 0.0, 1.0);
                if (cover <= 0.0) return vec4(0.0);
                vec3 p = vec3(q, bestAt);
                vec2 o = vec2(0.12, -0.12);
                vec3 n = normalize(o.xyy * body(p + o.xyy) + o.yyx * body(p + o.yyx) + o.yxy * body(p + o.yxy) + o.xxx * body(p + o.xxx));
                // Whose surface it is: the limb that glides (part 1), the chair (2) or the rest.
                float near = 10000.0, total = 0.0, limb = 0.0, chair = 0.0, served = 0.0;
                for (int i = 0; i < rods; i++) near = min(near, rod(at(i), p));
                for (int n = 0; n < rods; n++) {
                    int i = at(n);
                    float k = exp((near - rod(i, p)) * 5.0), part = rodC[i].w;
                    total += k;
                    if (part > 1.5) chair += k; else if (part > 0.5) { limb += k; served += k * (part - 1.0) * 2.5; }
                }
                if (seated && seat(p) < near - 0.05) { total = 1.0; limb = 0.0; chair = 1.0; served = 0.0; }
                float edge = pow(1.0 - clamp(n.z, 0.0, 1.0), 1.55);
                vec3 colour = mix(mix(paintC, paintB, 0.35), paintA, edge);
                float a = (0.1 + 0.95 * edge) * (chair > total * 0.5 ? 0.35 : 1.0) * mix(0.72, 1.15, limb / total);
                // What the nerve serves is lit through and through.
                served /= total;
                a += 0.34 * served * (1.0 - edge);
                colour = mix(colour, mix(paintB, paintA, 0.5 + 0.5 * edge), 0.8 * served);
                a = min(a, 1.0) * cover * fade;
                return vec4(colour * a, a);
            }
            void main() {
                // The first row read back is the picture's top one, so y is taken to go down.
                vec2 q = (gl_FragCoord.xy / size * 2.0 - 1.0) * vec2(size.x / size.y, -1.0) * halfHeight;
                float pixel = 2.0 * halfHeight / size.y;
                shown = glass(q, pixel);
                if (lit.y == 0) return;
                float d = 10000.0;
                for (int n = lit.x; n < lit.y; n++) {
                    int i = clamp(n, 0, ${GLOW_POINTS - 2});
                    if (nerve[i].z < 0.5) continue;
                    vec2 v = q - nerve[i].xy, w = nerve[i + 1].xy - nerve[i].xy;
                    d = min(d, length(v - w * clamp(dot(v, w) / max(dot(w, w), 0.0001), 0.0, 1.0)));
                }
                // Three soft bands of light, one in another.
                vec3 band = vec3($GLOW_REACH, 2.75, 1.5), soft = vec3(0.3 + 0.6 * pixel / line);
                vec3 a = vec3(0.07, 0.12, 0.25) * (1.0 - smoothstep(band - soft, band + soft, vec3(d / line)));
                float dim = (1.0 - a.x) * (1.0 - a.y) * (1.0 - a.z);
                shown = vec4(paintB * (1.0 - dim), 1.0 - dim) + shown * dim;
            }"""
    }
}

/** The body in outline, for a phone that can't draw the glass: a bright edge round a faint fill. Needs a layer of its own. */
internal fun DrawScope.drawOutline(body: GlideBody, camera: GlideCamera, look: Look, path: Path) {
    val rim = 1.3f * size.height / 190f
    // The chair, then the body, then the limb that glides, each hollowed out inside its edge.
    for ((part, edge, inside) in listOf(Triple(Part.CHAIR, 0.3f, 0.8f), Triple(Part.BODY, 0.55f, 0.8f), Triple(Part.LIMB, 0.95f, 0.72f))) {
        outline(body, part, camera, 0f, path)
        drawPath(path, look.paintA, alpha = edge)
        outline(body, part, camera, rim, path)
        drawPath(path, Color.Black, alpha = inside, blendMode = BlendMode.DstOut)
    }
    if (body.fades) {
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = size.height * FADE_FROM, endY = size.height),
            blendMode = BlendMode.DstOut,
        )
    }
}

private fun DrawScope.outline(body: GlideBody, part: Part, camera: GlideCamera, inset: Float, path: Path) {
    val s = camera.scale(size)
    path.rewind()
    val p = path.asAndroidPath()
    fun add(from: Vec, to: Vec, ra: Float, rb: Float) {
        val a = camera.place(from, size)
        val b = camera.place(to, size)
        p.addRod(a.x, a.y, b.x, b.y, max(ra * s - inset, 0.1f), max(rb * s - inset, 0.1f))
    }
    for (g in body.groups) for (r in g) if (r.part == part) add(r.a, r.b, r.ra, r.rb)
    // The seat, near enough edge on to be a rod across it.
    if (part == Part.CHAIR && body.seated) add(Vec(0f, -14.6f, -11f), Vec(0f, -14.6f, 23f), 2.6f, 2.6f)
}
