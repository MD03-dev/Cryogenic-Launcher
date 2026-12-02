package com.russoviller.cryogenic.ui.components

import android.graphics.BitmapFactory
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Cena 3D da cutscene do Liquid Glass: o personagem (skin da conta, modelo de jogador do Minecraft
 * montado em cubos com um quadradinho por pixel da skin), uma câmera de cinema com perspectiva e
 * três planos, e a estrela cadente andando no mundo 3D até bater no chão do limbo.
 * Tudo desenhado num drawVertices só por quadro (sem biblioteca 3D).
 */

// ---------------------------------------------------------------- vetores

internal class V3(@JvmField var x: Float, @JvmField var y: Float, @JvmField var z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = V3(x * k, y * k, z * k)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun len() = sqrt(x * x + y * y + z * z)
    fun norm(): V3 { val l = len(); return if (l < 1e-6f) V3(0f, 0f, 0f) else V3(x / l, y / l, z / l) }
}

private fun lerp(a: V3, b: V3, k: Float) = V3(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k, a.z + (b.z - a.z) * k)
private fun lerpF(a: Float, b: Float, k: Float) = a + (b - a) * k
private fun smoothK(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

/** Gira em torno do eixo Y: ângulo positivo leva a frente (+z) para +x. */
private fun rotY(p: V3, a: Float, c: V3): V3 {
    val s = sin(a); val co = cos(a)
    val dx = p.x - c.x; val dz = p.z - c.z
    return V3(c.x + dx * co + dz * s, p.y, c.z - dx * s + dz * co)
}

/** Gira em torno do eixo X: ângulo positivo leva a frente (+z) para cima (+y). */
private fun rotX(p: V3, a: Float, c: V3): V3 {
    val s = sin(a); val co = cos(a)
    val dy = p.y - c.y; val dz = p.z - c.z
    return V3(p.x, c.y + dy * co + dz * s, c.z - dy * s + dz * co)
}

// ---------------------------------------------------------------- câmera

internal class Cam(val eye: V3, target: V3, val fovDeg: Float) {
    val f = (target - eye).norm()
    val r = f.cross(V3(0f, 1f, 0f)).norm()
    val u = r.cross(f)

    /** Projeta na tela; z = profundidade (<= 0 atrás da câmera). */
    fun project(p: V3, size: Size, out: FloatArray): Float {
        val d = p - eye
        val z = d.dot(f)
        val focal = size.height * 0.5f / kotlin.math.tan(Math.toRadians(fovDeg / 2.0)).toFloat()
        if (z > 0.01f) {
            out[0] = size.width / 2f + focal * d.dot(r) / z
            out[1] = size.height / 2f - focal * d.dot(u) / z
        }
        return z
    }

    fun focal(size: Size) = size.height * 0.5f / kotlin.math.tan(Math.toRadians(fovDeg / 2.0)).toFloat()
}

// ---------------------------------------------------------------- modelo do jogador

internal enum class Part { HEAD, BODY, RARM, LARM, RLEG, LLEG }

/** Uma face de um cubo: grade de pixels da skin (cores já lidas). */
internal class Face(
    val part: Part,
    val p0: V3, val du: V3, val dv: V3,
    val nu: Int, val nv: Int,
    val normal: V3,
    val colors: IntArray,          // nu*nv, ARGB (0 = vazio)
    val faceShade: Float
)

class PlayerModel private constructor(private val faces: List<Face>) {
    companion object {
        /** Monta o modelo a partir da skin (PNG). [slim] null = detecta pela skin. */
        fun from(png: ByteArray?, fallback: ByteArray, slim: Boolean?): PlayerModel {
            val bmp = runCatching { png?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
                ?: BitmapFactory.decodeByteArray(fallback, 0, fallback.size)
            val w = bmp.width
            val h = bmp.height
            val scale = (w / 64).coerceAtLeast(1)
            val src = IntArray(w * h)
            bmp.getPixels(src, 0, w, 0, 0, w, h)
            bmp.recycle()
            val legacy = h * 2 == w
            //textura 64x64 (skins antigas 64x32 ganham braço e perna esquerdos espelhados)
            val tex = IntArray(64 * 64)
            for (y in 0 until 64) for (x in 0 until 64) {
                val sy = y * scale
                val sx = x * scale
                if (sy < h && sx < w) tex[y * 64 + x] = src[sy * w + sx]
            }
            if (legacy) {
                mirrorLimb(tex, 0, 16, 16, 48, 4, 12, 4)   // perna
                mirrorLimb(tex, 40, 16, 32, 48, 4, 12, 4)  // braço
            }
            val isSlim = slim ?: ((tex[20 * 64 + 54] ushr 24) == 0 && !legacy)
            val aw = if (isSlim) 3 else 4
            val faces = ArrayList<Face>(80)
            fun box(part: Part, x0: Float, y0: Float, z0: Float, bw: Int, bh: Int, bd: Int, u: Int, v: Int, inflate: Float, overlay: Boolean) {
                addBox(faces, tex, part, x0, y0, z0, bw, bh, bd, u, v, inflate, overlay)
            }
            box(Part.HEAD, -4f, 24f, -4f, 8, 8, 8, 0, 0, 0f, false)
            box(Part.HEAD, -4f, 24f, -4f, 8, 8, 8, 32, 0, 0.5f, true)
            box(Part.BODY, -4f, 12f, -2f, 8, 12, 4, 16, 16, 0f, false)
            box(Part.BODY, -4f, 12f, -2f, 8, 12, 4, 16, 32, 0.25f, true)
            box(Part.RARM, -4f - aw, 12f, -2f, aw, 12, 4, 40, 16, 0f, false)
            box(Part.RARM, -4f - aw, 12f, -2f, aw, 12, 4, 40, 32, 0.25f, true)
            box(Part.LARM, 4f, 12f, -2f, aw, 12, 4, 32, 48, 0f, false)
            box(Part.LARM, 4f, 12f, -2f, aw, 12, 4, 48, 48, 0.25f, true)
            box(Part.RLEG, -4f, 0f, -2f, 4, 12, 4, 0, 16, 0f, false)
            box(Part.RLEG, -4f, 0f, -2f, 4, 12, 4, 0, 32, 0.25f, true)
            box(Part.LLEG, 0f, 0f, -2f, 4, 12, 4, 16, 48, 0f, false)
            box(Part.LLEG, 0f, 0f, -2f, 4, 12, 4, 0, 48, 0.25f, true)
            return PlayerModel(faces)
        }

        /** Copia um membro da direita para a esquerda espelhado (como o jogo faz com skins 64x32). */
        private fun mirrorLimb(tex: IntArray, su: Int, sv: Int, du: Int, dv: Int, w: Int, h: Int, d: Int) {
            fun copy(sx: Int, sy: Int, dx: Int, dy: Int, rw: Int, rh: Int) {
                for (y in 0 until rh) for (x in 0 until rw) tex[(dy + y) * 64 + dx + x] = tex[(sy + y) * 64 + sx + (rw - 1 - x)]
            }
            copy(su + d, sv, du + d, dv, w, d)                 // topo
            copy(su + d + w, sv, du + d + w, dv, w, d)         // baixo
            copy(su, sv + d, du + d + w, dv + d, d, h)         // lado direito -> esquerdo
            copy(su + d, sv + d, du + d, dv + d, w, h)         // frente
            copy(su + d + w, sv + d, du, dv + d, d, h)         // lado esquerdo -> direito
            copy(su + d + d + w, sv + d, du + d + d + w, dv + d, w, h) // costas
        }

        private fun addBox(
            out: MutableList<Face>, tex: IntArray, part: Part,
            x0: Float, y0: Float, z0: Float, w: Int, h: Int, d: Int, u: Int, v: Int, e: Float, overlay: Boolean
        ) {
            val ax0 = x0 - e; val ay0 = y0 - e; val az0 = z0 - e
            val ax1 = x0 + w + e; val ay1 = y0 + h + e; val az1 = z0 + d + e
            val sx = (w + 2 * e) / w; val sy = (h + 2 * e) / h; val sz = (d + 2 * e) / d
            fun region(ru: Int, rv: Int, nu: Int, nv: Int): IntArray {
                val c = IntArray(nu * nv)
                for (j in 0 until nv) for (i in 0 until nu) {
                    var px = tex[(rv + j) * 64 + ru + i]
                    val a = px ushr 24
                    px = if (overlay) { if (a < 20) 0 else px or (0xFF shl 24) } else px or (0xFF shl 24)
                    c[j * nu + i] = px
                }
                return c
            }
            // frente (+z)
            out += Face(part, V3(ax0, ay1, az1), V3(sx, 0f, 0f), V3(0f, -sy, 0f), w, h, V3(0f, 0f, 1f), region(u + d, v + d, w, h), 0.9f)
            // costas (-z)
            out += Face(part, V3(ax1, ay1, az0), V3(-sx, 0f, 0f), V3(0f, -sy, 0f), w, h, V3(0f, 0f, -1f), region(u + d + d + w, v + d, w, h), 0.9f)
            // lado direito do personagem (-x)
            out += Face(part, V3(ax0, ay1, az0), V3(0f, 0f, sz), V3(0f, -sy, 0f), d, h, V3(-1f, 0f, 0f), region(u, v + d, d, h), 0.78f)
            // lado esquerdo (+x)
            out += Face(part, V3(ax1, ay1, az1), V3(0f, 0f, -sz), V3(0f, -sy, 0f), d, h, V3(1f, 0f, 0f), region(u + d + w, v + d, d, h), 0.78f)
            // topo (+y)
            out += Face(part, V3(ax0, ay1, az0), V3(sx, 0f, 0f), V3(0f, 0f, sz), w, d, V3(0f, 1f, 0f), region(u + d, v, w, d), 1f)
            // baixo (-y)
            out += Face(part, V3(ax0, ay0, az1), V3(sx, 0f, 0f), V3(0f, 0f, -sz), w, d, V3(0f, -1f, 0f), region(u + d + w, v, w, d), 0.6f)
        }
    }

    // buffers reaproveitados entre quadros
    private var verts = FloatArray(0)
    private var cols = IntArray(0)
    private val tmp = FloatArray(2)

    /**
     * Desenha o personagem.
     * @param bodyYaw giro do corpo todo; [headYaw]/[headPitch] relativos ao corpo
     * @param light direção (normalizada) da luz da estrela e sua força
     */
    internal fun draw(
        scope: DrawScope, cam: Cam, bodyYaw: Float, headYaw: Float, headPitch: Float, armSwing: Float,
        light: V3, lightPower: Float, lightTint: Color, alpha: Float
    ) {
        if (alpha <= 0f) return
        val size = scope.size
        val neck = V3(0f, 24f, 0f)
        val origin = V3(0f, 0f, 0f)
        val rShoulder = V3(-5f, 22f, 0f)
        val lShoulder = V3(5f, 22f, 0f)
        fun xf(p: V3, part: Part): V3 {
            var q = p
            when (part) {
                Part.HEAD -> { q = rotX(q, headPitch, neck); q = rotY(q, headYaw, neck) }
                Part.RARM -> q = rotX(q, armSwing, rShoulder)
                Part.LARM -> q = rotX(q, -armSwing, lShoulder)
                else -> {}
            }
            return rotY(q, bodyYaw, origin)
        }
        fun xn(n: V3, part: Part): V3 {
            var q = n
            when (part) {
                Part.HEAD -> { q = rotX(q, headPitch, origin); q = rotY(q, headYaw, origin) }
                Part.RARM -> q = rotX(q, armSwing, origin)
                Part.LARM -> q = rotX(q, -armSwing, origin)
                else -> {}
            }
            return rotY(q, bodyYaw, origin)
        }
        // faces visíveis, ordenadas de trás para a frente
        class Vis(val face: Face, val depth: Float, val n: V3, val p0: V3, val du: V3, val dv: V3)
        val vis = ArrayList<Vis>(faces.size)
        var quads = 0
        for (fc in faces) {
            val n = xn(fc.normal, fc.part)
            val p0 = xf(fc.p0, fc.part)
            val pu = xf(fc.p0 + fc.du, fc.part) - p0
            val pv = xf(fc.p0 + fc.dv, fc.part) - p0
            val center = p0 + pu * (fc.nu / 2f) + pv * (fc.nv / 2f)
            if (n.dot(center - cam.eye) >= 0f) continue
            val depth = (center - cam.eye).dot(cam.f)
            if (depth < 1f) continue
            vis += Vis(fc, depth, n, p0, pu, pv)
            quads += fc.nu * fc.nv
        }
        vis.sortByDescending { it.depth }
        if (verts.size < quads * 12) { verts = FloatArray(quads * 12); cols = IntArray(quads * 6) }
        var vi = 0
        var ci = 0
        val fill = V3(0.3f, 0.6f, 0.75f).norm()
        val tr = lightTint.red; val tg = lightTint.green; val tb = lightTint.blue
        for (v in vis) {
            val fc = v.face
            // luz: ambiente fraca + preenchimento frio + luz da estrela (colorida)
            val key = max(0f, v.n.dot(light)) * lightPower
            val fl = max(0f, v.n.dot(fill)) * 0.22f
            val base = (0.30f + fl) * fc.faceShade
            val lr = base + key * tr; val lg = base + key * tg; val lb = base + key * tb
            // grade de vértices projetados da face
            val gw = fc.nu + 1
            val gh = fc.nv + 1
            val gx = FloatArray(gw * gh)
            val gy = FloatArray(gw * gh)
            var bad = false
            for (j in 0 until gh) for (i in 0 until gw) {
                val p = V3(v.p0.x + v.du.x * i + v.dv.x * j, v.p0.y + v.du.y * i + v.dv.y * j, v.p0.z + v.du.z * i + v.dv.z * j)
                if (cam.project(p, size, tmp) < 0.5f) { bad = true; break }
                gx[j * gw + i] = tmp[0]; gy[j * gw + i] = tmp[1]
            }
            if (bad) continue
            for (j in 0 until fc.nv) for (i in 0 until fc.nu) {
                val c = fc.colors[j * fc.nu + i]
                if (c == 0) continue
                val r = min(255f, ((c shr 16) and 0xFF) * lr).toInt()
                val g = min(255f, ((c shr 8) and 0xFF) * lg).toInt()
                val b = min(255f, (c and 0xFF) * lb).toInt()
                val a = (255 * alpha).toInt().coerceIn(0, 255)
                val col = (a shl 24) or (r shl 16) or (g shl 8) or b
                val i00 = j * gw + i; val i10 = i00 + 1; val i01 = i00 + gw; val i11 = i01 + 1
                // dois triângulos
                verts[vi++] = gx[i00]; verts[vi++] = gy[i00]
                verts[vi++] = gx[i10]; verts[vi++] = gy[i10]
                verts[vi++] = gx[i11]; verts[vi++] = gy[i11]
                verts[vi++] = gx[i00]; verts[vi++] = gy[i00]
                verts[vi++] = gx[i11]; verts[vi++] = gy[i11]
                verts[vi++] = gx[i01]; verts[vi++] = gy[i01]
                repeat(6) { cols[ci++] = col }
            }
        }
        if (vi == 0) return
        val paint = android.graphics.Paint().apply { isAntiAlias = false }
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawVertices(
                android.graphics.Canvas.VertexMode.TRIANGLES, vi, verts, 0, null, 0, cols, 0, null, 0, 0, paint
            )
        }
    }
}

// ---------------------------------------------------------------- roteiro 3D

/** Tempos dos planos (s). */
internal const val SHOT1 = 1.8f   // céu: a estrela cadente cruza o céu
internal const val SHOT2 = 3.5f   // close de baixo: o personagem olha para cima seguindo a estrela
internal const val SHOT3 = 5.4f   // por trás do personagem: a estrela desce e bate no chão

/** Caminho da estrela no mundo (Catmull-Rom com tempos), até o impacto no chão em [tBoom]. */
internal fun starWorld(t: Float, tBoom: Float): V3 {
    val keys = floatArrayOf(SHOT1 - 0.2f, SHOT2 - 0.2f, 4.7f, SHOT3 + 0.1f, tBoom)
    val pts = arrayOf(
        V3(-260f, 170f, 300f),
        V3(-70f, 105f, 95f),
        V3(4f, 56f, 6f),
        V3(80f, 72f, -150f),
        IMPACT
    )
    if (t <= keys[0]) return pts[0]
    if (t >= keys[4]) return pts[4]
    var s = 0
    while (s < 3 && t > keys[s + 1]) s++
    val k = (t - keys[s]) / (keys[s + 1] - keys[s])
    val p0 = if (s == 0) pts[0] - (pts[1] - pts[0]) else pts[s - 1]
    val p1 = pts[s]
    val p2 = pts[s + 1]
    val p3 = if (s + 2 > 4) pts[4] + (pts[4] - pts[3]) else pts[s + 2]
    val k2 = k * k; val k3 = k2 * k
    return (p1 * 2f + (p2 - p0) * k + (p0 * 2f - p1 * 5f + p2 * 4f - p3) * k2 + (p1 * 3f - p0 - p2 * 3f + p3) * k3) * 0.5f
}

/** Ponto do chão onde a estrela bate. */
internal val IMPACT = V3(150f, 0f, -360f)

/** Câmera de cada plano. */
internal fun cutsceneCam(t: Float, tBoom: Float): Cam = when {
    t < SHOT2 -> {
        // 1) do lado do personagem olhando o céu; acompanha a estrela de leve
        val k = smoothK((t - SHOT1) / (SHOT2 - SHOT1))
        val star = starWorld(t, tBoom)
        val base = V3(-160f, 190f, 260f)
        Cam(V3(14f, 26f, 40f), lerp(base, star, 0.55f + 0.25f * k), 62f)
    }
    t < SHOT3 -> {
        // 2) close de baixo para cima no rosto, girando devagar
        val k = smoothK((t - SHOT2) / (SHOT3 - SHOT2))
        val ang = lerpF(0.55f, -0.35f, k)
        val eye = V3(sin(ang) * 25f, 21f + k * 2f, cos(ang) * 25f)
        Cam(eye, V3(0f, 29f + k * 2f, 0f), 50f)
    }
    else -> {
        // 3) por trás do personagem, baixo: ele de costas olhando a estrela cair longe
        val k = smoothK((t - SHOT3) / (tBoom - SHOT3))
        Cam(V3(20f + k * 3f, 11f, 60f + k * 6f), V3(70f, 36f - k * 10f, -230f), 60f)
    }
}

/** Giro do corpo: de frente no início, vira para trás seguindo a estrela que passou por cima. */
internal fun bodyYawAt(t: Float): Float = 3.14159f * smoothK((t - 5.25f) / 0.9f) * 0.9f

private class Mote(val p: V3, val s: Float, val ph: Float)

/** Estado e desenho da cena 3D. */
class CutsceneScene(val model: PlayerModel?) {
    private var headYaw = 0f
    private var headPitch = 0f
    private var lastT = -1f
    private val tmp = FloatArray(2)
    private val motes = Random(77).let { r ->
        List(160) { Mote(V3(-260f + r.nextFloat() * 520f, r.nextFloat() * 220f, -480f + r.nextFloat() * 700f), 0.6f + r.nextFloat() * 1.6f, r.nextFloat() * 6.28f) }
    }

    /** Ponto da tela onde a estrela bate (câmera do plano 3 no momento do impacto). */
    fun impactOnScreen(size: Size, tBoom: Float): Offset {
        val cam = cutsceneCam(tBoom, tBoom)
        return if (cam.project(IMPACT, size, tmp) > 0f) Offset(tmp[0], tmp[1]) else Offset(size.width * 0.6f, size.height * 0.7f)
    }

    fun draw(scope: DrawScope, t: Float, tBoom: Float, alpha: Float, ice: Color, aurora: Color, drawStarHead: DrawScope.(Offset, Float) -> Unit) {
        if (alpha <= 0f || t < SHOT1) return
        val size = scope.size
        val cam = cutsceneCam(t, tBoom)
        val star = starWorld(t, tBoom)
        val dt = if (lastT < 0f) 0.016f else (t - lastT).coerceIn(0f, 0.1f)
        lastT = t
        // cabeça segue a estrela (relativo ao corpo), suave
        val bodyYaw = bodyYawAt(t)
        val neck = V3(0f, 26f, 0f)
        val look = if (t >= tBoom) IMPACT else star
        val d = rotY(look - neck, -bodyYaw, V3(0f, 0f, 0f))
        val wantYaw = atan2(d.x, d.z).coerceIn(-1.35f, 1.35f)
        val wantPitch = atan2(d.y, sqrt(d.x * d.x + d.z * d.z)).coerceIn(-0.6f, 0.85f)
        val follow = 1f - kotlin.math.exp(-dt * 7f)
        headYaw += (wantYaw - headYaw) * follow
        headPitch += (wantPitch - headPitch) * follow

        // chão do limbo: linhas finas em perspectiva que somem na distância
        val ground = Color(0xFF8FA6FF)
        for (gz in -14..3) {
            val z = gz * 40f
            line3(scope, cam, V3(-320f, 0f, z), V3(320f, 0f, z), ground, 0.05f * alpha * fadeZ(z), 1f)
        }
        for (gx in -8..8) {
            val x = gx * 40f
            line3(scope, cam, V3(x, 0f, -560f), V3(x, 0f, 120f), ground, 0.04f * alpha, 1f)
        }
        // luz da estrela no chão
        val sg = V3(star.x, 0f, star.z)
        val glowPow = (1f - star.y / 260f).coerceIn(0f, 1f) * alpha
        if (cam.project(sg, size, tmp) > 70f && t < tBoom) {
            val r = (cam.focal(size) * 70f / max(1f, (sg - cam.eye).dot(cam.f))).coerceAtMost(size.minDimension * 0.5f)
            scope.drawOval(
                brush = Brush.radialGradient(listOf(aurora.copy(alpha = 0.35f * glowPow), Color.Transparent), center = Offset(tmp[0], tmp[1]), radius = r.coerceAtLeast(1f)),
                topLeft = Offset(tmp[0] - r, tmp[1] - r * 0.35f),
                size = Size(r * 2f, r * 0.7f)
            )
        }
        // sombra/brilho embaixo do personagem
        if (cam.project(V3(0f, 0f, 0f), size, tmp) > 1f) {
            val r = cam.focal(size) * 20f / max(1f, (V3(0f, 0f, 0f) - cam.eye).dot(cam.f))
            scope.drawOval(
                brush = Brush.radialGradient(listOf(ice.copy(alpha = 0.16f * alpha), Color.Transparent), center = Offset(tmp[0], tmp[1]), radius = r.coerceAtLeast(1f)),
                topLeft = Offset(tmp[0] - r, tmp[1] - r * 0.4f),
                size = Size(r * 2f, r * 0.8f)
            )
        }
        // poeira flutuando no ar (profundidade de verdade)
        for (m in motes) {
            val p = V3(m.p.x, m.p.y + sin(t * 0.8f + m.ph) * 3f, m.p.z)
            val z = cam.project(p, size, tmp)
            if (z < 4f) continue
            val rr = (cam.focal(size) * m.s * 0.4f / z).coerceIn(0.4f, 6f)
            val tw = 0.5f + 0.5f * sin(t * 2.2f + m.ph)
            scope.drawCircle(ice.copy(alpha = (0.45f * tw * alpha * fadeZ(p.z)).coerceIn(0f, 1f)), rr, Offset(tmp[0], tmp[1]))
        }
        // personagem e estrela na ordem certa (a estrela some atrás dele quando está mais longe)
        val toStar = (star - V3(0f, 20f, 0f))
        val near = (1f - toStar.len() / 260f).coerceIn(0f, 1f)
        val starBehind = (star - cam.eye).dot(cam.f) > (V3(0f, 20f, 0f) - cam.eye).dot(cam.f)
        if (starBehind) drawShootingStar(scope, cam, t, tBoom, star, alpha, ice, aurora, drawStarHead)
        model?.draw(
            scope, cam, bodyYaw, headYaw, headPitch, sin(t * 1.7f) * 0.06f,
            toStar.norm(), 0.25f + 1.1f * near * near, Color(0xFFD9C8FF), alpha
        )
        if (!starBehind) drawShootingStar(scope, cam, t, tBoom, star, alpha, ice, aurora, drawStarHead)
        drawBars(scope, t, tBoom)
    }

    private fun drawShootingStar(
        scope: DrawScope, cam: Cam, t: Float, tBoom: Float, star: V3, alpha: Float, ice: Color, aurora: Color,
        drawStarHead: DrawScope.(Offset, Float) -> Unit
    ) {
        val size = scope.size
        if (t < tBoom) {
            var prev: Offset? = null
            var prevW = 0f
            val steps = 30
            for (i in steps downTo 0) {
                val tt = t - 0.75f * i / steps
                if (tt < SHOT1 - 0.2f) continue
                val q = starWorld(tt, tBoom)
                val z = cam.project(q, size, tmp)
                if (z < 2f) { prev = null; continue }
                val k = 1f - i / steps.toFloat()
                val w = (cam.focal(size) * 3.2f / z * k).coerceIn(1.2f * scope.density * k, 46f)
                val cur = Offset(tmp[0], tmp[1])
                if (prev != null && (cur - prev).getDistance() < size.maxDimension) {
                    scope.drawLine((if (i % 2 == 0) aurora else ice).copy(alpha = (0.15f + 0.7f * k) * k * alpha), prev, cur, (w + prevW) / 2f, StrokeCap.Round)
                }
                prev = cur; prevW = w
            }
            val z = cam.project(star, size, tmp)
            if (z > 2f) {
                val r = (cam.focal(size) * 5.5f / z).coerceIn(3.5f * scope.density, size.minDimension * 0.08f)
                scope.drawStarHead(Offset(tmp[0], tmp[1]), r * alpha)
            }
        }
    }

    private fun drawBars(scope: DrawScope, t: Float, tBoom: Float) {
        val size = scope.size
        // faixas de cinema e corte entre os planos (piscada no preto)
        val bar = size.height * 0.085f * smoothK((t - SHOT1) / 0.6f) * (1f - smoothK((t - tBoom) / 0.3f))
        if (bar > 0f) {
            scope.drawRect(Color.Black, Offset.Zero, Size(size.width, bar))
            scope.drawRect(Color.Black, Offset(0f, size.height - bar), Size(size.width, bar))
        }
        var cut = 0f
        for (c in floatArrayOf(SHOT2, SHOT3)) cut = max(cut, 1f - smoothK(abs(t - c) / 0.14f))
        cut = max(cut, 1f - smoothK((t - SHOT1) / 0.5f))
        if (cut > 0f) scope.drawRect(Color.Black.copy(alpha = cut))
    }

    private fun fadeZ(z: Float) = (1f - (-z - 200f) / 380f).coerceIn(0f, 1f)

    private fun line3(scope: DrawScope, cam: Cam, a: V3, b: V3, color: Color, alpha: Float, width: Float) {
        if (alpha <= 0.002f) return
        // recorta o segmento na frente da câmera
        val za = (a - cam.eye).dot(cam.f)
        val zb = (b - cam.eye).dot(cam.f)
        if (za < 2f && zb < 2f) return
        var pa = a; var pb = b
        if (za < 2f) pa = lerp(a, b, (2f - za) / (zb - za))
        if (zb < 2f) pb = lerp(b, a, (2f - zb) / (za - zb))
        val o = FloatArray(2)
        cam.project(pa, scope.size, o); val sa = Offset(o[0], o[1])
        cam.project(pb, scope.size, o); val sb = Offset(o[0], o[1])
        scope.drawLine(color.copy(alpha = alpha.coerceIn(0f, 1f)), sa, sb, width * scope.density)
    }
}
