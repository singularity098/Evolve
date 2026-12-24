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

/** Where [p] falls on a canvas of [size] seen by this camera, and how many pixels a centimetre is. */
internal fun GlideCamera.scale(size: Size) = size.height / (2 * half)

internal fun GlideCamera.place(p: Vec, size: Size): Offset {
    val s = scale(size)
    val d = p - centre
    return Offset(size.width / 2 + (d dot right) * s, size.height / 2 - (d dot up) * s)
}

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
 * Draws bodies of glass off screen, on a thread of its own, so the rest of the app never waits for
 * one: a slow phone shows fewer frames of the figure, nothing else.
 */
internal class GlassRenderer {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "glass") }.asCoroutineDispatcher()

    // Both only touched on the thread.
    private var gl: GlassGl? = null
    private var broken = false

    /** [body] seen by [camera], [w] x [h] pixels, or null if this phone can't. */
    suspend fun draw(id: String, body: GlideBody, camera: GlideCamera, look: Look, w: Int, h: Int, into: GlassPictures): ImageBitmap? =
        withContext(thread) {
            if (broken) return@withContext null
            // The system can take the graphics context away: once more with a new one before giving up.
            repeat(2) {
                try {
                    val g = gl ?: GlassGl().also { gl = it }
                    return@withContext g.draw(id, body, camera, look, w, h, into.next(w, h)).asImageBitmap()
                } catch (e: IllegalStateException) {
                    Log.w("evolve", "the glass figure couldn't be drawn", e)
                    gl?.close()
                    gl = null
                }
            }
            broken = true
            null
        }

    fun close() {
        thread.executor.execute {
            gl?.close()
            gl = null
        }
        thread.close()
    }
}

/** An OpenGL ES 3 context with nothing on screen, and the shaders it has made, one a glide. */
private class GlassGl {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val programs = HashMap<String, GlassProgram>()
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
        val version = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, version, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no context" }
        val tiny = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        surface = EGL14.eglCreatePbufferSurface(display, configs[0], tiny, 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "context not current" }
        GLES30.glGenFramebuffers(1, target, 0)
        GLES30.glGenRenderbuffers(1, target, 1)
    }

    fun draw(id: String, body: GlideBody, camera: GlideCamera, look: Look, w: Int, h: Int, into: Bitmap): Bitmap {
        val program = programs.getOrPut(id) { GlassProgram(body) }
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
        program.draw(body, camera, look, w, h)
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
 * The body as glass, bright where it turns away from the eye. Each pixel follows a line of sight
 * until it meets the body, whose rods melt into one another where they join. The shader is written
 * out for the rods of one glide, as in [sample]; only where they are changes.
 */
private class GlassProgram(sample: GlideBody) {
    private val groups = sample.groups.indices.filter { sample.groups[it].isNotEmpty() }
    private val count = sample.groups.sumOf { it.size }
    private val program = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()
    private val rodA = FloatArray(count * 4)
    private val rodB = FloatArray(count * 4)
    private val bounds = FloatArray(groups.size * 4)

    init {
        GLES30.glAttachShader(program, shader(GLES30.GL_VERTEX_SHADER, WHOLE_PICTURE))
        GLES30.glAttachShader(program, shader(GLES30.GL_FRAGMENT_SHADER, source(sample)))
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "the glass didn't link: " + GLES30.glGetProgramInfoLog(program) }
    }

    private fun shader(type: Int, source: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, source)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "the glass didn't compile: " + GLES30.glGetShaderInfoLog(s) }
        return s
    }

    fun draw(body: GlideBody, camera: GlideCamera, look: Look, w: Int, h: Int) {
        var i = 0
        groups.forEachIndexed { k, g ->
            val rods = body.groups[g]
            var middle = Vec(0f, 0f, 0f)
            for (r in rods) {
                put(rodA, i, r.a, r.ra)
                put(rodB, i, r.b, r.rb)
                middle += (r.a + r.b) * (0.5f / rods.size)
                i++
            }
            put(bounds, k, middle, rods.maxOf { max((it.a - middle).length + it.ra, (it.b - middle).length + it.rb) })
        }
        GLES30.glUseProgram(program)
        GLES30.glUniform4fv(place("rodA"), count, rodA, 0)
        GLES30.glUniform4fv(place("rodB"), count, rodB, 0)
        GLES30.glUniform4fv(place("bounds"), groups.size, bounds, 0)
        GLES30.glUniform2f(place("size"), w.toFloat(), h.toFloat())
        GLES30.glUniform1f(place("halfHeight"), camera.half)
        set("centre", camera.centre)
        set("right", camera.right)
        set("up", camera.up)
        set("toEye", camera.toEye)
        set("paintA", look.paintA)
        set("paintB", look.paintB)
        set("paintC", look.paintC)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun put(into: FloatArray, i: Int, v: Vec, w: Float) {
        into[i * 4] = v.x
        into[i * 4 + 1] = v.y
        into[i * 4 + 2] = v.z
        into[i * 4 + 3] = w
    }

    private fun place(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }
    private fun set(name: String, v: Vec) = GLES30.glUniform3f(place(name), v.x, v.y, v.z)
    private fun set(name: String, c: Color) = GLES30.glUniform3f(place(name), c.red, c.green, c.blue)

    private fun source(sample: GlideBody): String {
        val distance = StringBuilder()
        val nearest = StringBuilder()
        val weights = StringBuilder()
        var i = 0
        groups.forEachIndexed { k, g ->
            // Far from a group, the distance to the ball round it is enough.
            distance.append("s = length(p - bounds[$k].xyz) - bounds[$k].w; if (s > 9.0) { d = min(d, s); } else { e = 10000.0;\n")
            for (r in sample.groups[g]) {
                distance.append("e = melt(e, rod(p, rodA[$i], rodB[$i]), ${r.blend});\n")
                nearest.append("near = min(near, rod(p, rodA[$i], rodB[$i]));\n")
                weights.append("k = exp((near - rod(p, rodA[$i], rodB[$i])) * 5.0); total += k;")
                if (r.part == Part.LIMB) weights.append(" limb += k;")
                if (r.part == Part.CHAIR) weights.append(" chair += k;")
                weights.append("\n")
                i++
            }
            distance.append("d = min(d, e); }\n")
        }
        if (sample.seated) {
            distance.append("d = min(d, seat(p));\n")
            weights.append("if (seat(p) < near - 0.05) { limb = 0.0; chair = total; }\n")
        }
        val fade = if (sample.seated) "1.0" else "1.0 - clamp((at.y / size.y - $FADE_FROM) / ${1 - FADE_FROM}, 0.0, 1.0)"
        return """#version 300 es
            precision highp float;
            uniform vec4 rodA[$count];
            uniform vec4 rodB[$count];
            uniform vec4 bounds[${groups.size}];
            uniform vec2 size;
            uniform float halfHeight;
            uniform vec3 centre, right, up, toEye, paintA, paintB, paintC;
            out vec4 shown;

            float rod(vec3 p, vec4 a, vec4 b) {
                vec3 v = p - a.xyz, w = b.xyz - a.xyz;
                float h = clamp(dot(v, w) / max(dot(w, w), 0.0001), 0.0, 1.0);
                return length(v - w * h) - mix(a.w, b.w, h);
            }
            float melt(float a, float b, float k) {
                float h = max(k - abs(a - b), 0.0) / k;
                return min(a, b) - h * h * k * 0.25;
            }
            float seat(vec3 p) {
                vec3 d = abs(p - vec3(0.0, -14.6, 6.0)) - vec3(16.0, 0.4, 18.0);
                return length(max(d, 0.0)) + min(max(d.x, max(d.y, d.z)), 0.0) - 1.5;
            }
            float body(vec3 p) {
                float d = 10000.0, e, s;
                $distance
                return d;
            }
            void main() {
                // The first row read back is the picture's top one, so y is taken to go down.
                vec2 at = gl_FragCoord.xy;
                shown = vec4(0.0);
                float fade = $fade;
                if (fade <= 0.0) return;
                vec2 q = (at / size * 2.0 - 1.0) * vec2(size.x / size.y, -1.0) * halfHeight;
                vec3 from = centre + right * q.x + up * q.y + toEye * 75.0;
                float pixel = 2.0 * halfHeight / size.y;
                float t = 0.0, best = 10000.0, bestAt = 0.0;
                bool hit = false;
                for (int i = 0; i < 72; i++) {
                    float d = body(from - toEye * t);
                    if (d < best) { best = d; bestAt = t; }
                    if (d < 0.03) { hit = true; break; }
                    t += d * 0.92;
                    if (t > 150.0) break;
                }
                // A near miss covers part of the pixel, which keeps the edges smooth.
                float cover = hit ? 1.0 : clamp(1.0 - best / pixel, 0.0, 1.0);
                if (cover <= 0.0) return;
                vec3 p = from - toEye * bestAt;
                vec2 o = vec2(0.12, -0.12);
                vec3 n = normalize(o.xyy * body(p + o.xyy) + o.yyx * body(p + o.yyx) + o.yxy * body(p + o.yxy) + o.xxx * body(p + o.xxx));
                float near = 10000.0, k, total = 0.0, limb = 0.0, chair = 0.0;
                $nearest
                $weights
                float edge = pow(1.0 - clamp(dot(n, toEye), 0.0, 1.0), 1.55);
                vec3 colour = mix(mix(paintC, paintB, 0.35), paintA, edge);
                float a = (0.1 + 0.95 * edge) * (chair > total * 0.5 ? 0.35 : 1.0) * mix(0.72, 1.15, limb / total);
                a = min(a, 1.0) * cover * fade;
                shown = vec4(colour * a, a);
            }
        """.trimIndent()
    }

    private companion object {
        /** One triangle that covers the whole picture. */
        const val WHOLE_PICTURE = """#version 300 es
            void main() {
                gl_Position = vec4(vec2((gl_VertexID << 1) & 2, gl_VertexID & 2) * 2.0 - 1.0, 0.0, 1.0);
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
    if (!body.seated) {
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
