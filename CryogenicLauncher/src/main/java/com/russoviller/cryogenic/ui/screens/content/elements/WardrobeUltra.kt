/*
 * Cryogenic Launcher (unofficial modified version of Zalith Launcher 2)
 * Copyright (C) 2026 RussoViller
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.russoviller.cryogenic.ui.screens.content.elements

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import com.russoviller.cryogenic.R
import com.russoviller.cryogenic.ui.components.CryoGlassColors
import com.russoviller.cryogenic.ui.components.PetModelView
import com.russoviller.cryogenic.ui.components.cryoBackground
import com.russoviller.cryogenic.ui.components.cryoGradient
import com.russoviller.cryogenic.ui.components.cryoLiquid
import com.russoviller.cryogenic.ui.components.cryoLiquidRim
import com.russoviller.cryogenic.ui.components.safeRadialGradient
import com.russoviller.petlib.ArmModel
import com.russoviller.petlib.PetAnimation
import com.russoviller.petlib.PetTapReaction
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * Guarda-roupa "Ultra": vidro mais fechado (o fundo quase não aparece), palco com piso e pedestal
 * onde o personagem pisa de verdade, e o personagem vivo com o tempo (olha para os lados, acena).
 */

/**
 * Janela do guarda-roupa sobre um fundo desfocado (Android 12+, quando o aparelho permite) e
 * escurecido: o que está atrás não compete com a tela.
 */
@Composable
fun WardrobeWindowBackdrop() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) {
            window.setDimAmount(0.55f)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply { blurBehindRadius = 48 }
                }
            }
        }
        onDispose { }
    }
}

/**
 * Vidro do guarda-roupa. Com Liquid Glass: vidro escuro e denso (quase opaco), película clara,
 * reflexo no topo, chanfro interno e aro de luz; sem Liquid Glass: painel escuro com aro do tema.
 */
fun Modifier.wardrobeGlass(shape: Shape, radius: Dp, liquid: Boolean): Modifier {
    val deep = CryoGlassColors.Deep
    val navy = CryoGlassColors.Navy
    val ice = CryoGlassColors.Ice
    val aurora = CryoGlassColors.Aurora
    val base = this
        .drawBehind {
            //sombra macia embaixo do vidro
            val r = radius.toPx().coerceAtMost(size.minDimension / 2f)
            for (i in 1..4) {
                val grow = i * 2.dp.toPx()
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.14f / i),
                    topLeft = Offset(-grow, -grow + 4.dp.toPx()),
                    size = Size(size.width + grow * 2, size.height + grow * 2),
                    cornerRadius = CornerRadius(r + grow),
                    style = Stroke(2.6.dp.toPx())
                )
            }
        }
        .clip(shape)
    return base.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val fill = if (liquid) Brush.verticalGradient(listOf(navy.copy(alpha = 0.86f), deep.copy(alpha = 0.93f), deep.copy(alpha = 0.96f)))
        else Brush.linearGradient(listOf(deep.copy(alpha = 0.95f), navy.copy(alpha = 0.92f), deep.copy(alpha = 0.97f)))
        val band = minOf(size.height * 0.5f, 60.dp.toPx()).coerceAtLeast(1f)
        val sheen = Brush.verticalGradient(
            listOf(Color.White.copy(alpha = if (liquid) 0.20f else 0.08f), Color.White.copy(alpha = 0.03f), Color.Transparent),
            startY = 0f, endY = band
        )
        val glowR = size.minDimension.coerceAtLeast(1f)
        val tint = safeRadialGradient(
            listOf(aurora.copy(alpha = 0.16f), Color.Transparent),
            center = Offset(size.width, 0f),
            radius = glowR
        )
        val tint2 = safeRadialGradient(
            listOf(ice.copy(alpha = 0.12f), Color.Transparent),
            center = Offset(0f, size.height),
            radius = glowR
        )
        val inset = 3.dp.toPx()
        val bevel = if (liquid && size.minDimension > inset * 4)
            shape.createOutline(Size(size.width - inset * 2, size.height - inset * 2), layoutDirection, this) else null
        val stroke = (if (liquid) 1.8.dp else 1.2.dp).toPx()
        val border = shape.createOutline(Size(size.width - stroke, size.height - stroke), layoutDirection, this)
        val rim = if (liquid) cryoLiquidRimBrush() else Brush.linearGradient(listOf(ice.copy(alpha = 0.7f), ice.copy(alpha = 0.08f), aurora.copy(alpha = 0.45f)))
        onDrawWithContent {
            drawOutline(outline, fill)
            drawCircle(tint, glowR, Offset(size.width, 0f))
            drawCircle(tint2, glowR, Offset(0f, size.height))
            drawOutline(outline, sheen)
            bevel?.let { translate(inset, inset) { drawOutline(it, Color.White.copy(alpha = 0.10f), style = Stroke(1.4.dp.toPx())) } }
            drawContent()
            translate(stroke / 2f, stroke / 2f) { drawOutline(border, rim, style = Stroke(stroke)) }
        }
    }
}

private fun cryoLiquidRimBrush(): Brush = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.85f), Color.White.copy(alpha = 0.18f), CryoGlassColors.Ice.copy(alpha = 0.55f))
)

/**
 * Personagem vivo: fica parado respirando e, de tempos em tempos, olha para os lados ou acena.
 * As trocas são suaves (passagem longa entre as animações).
 */
@Composable
private fun rememberIdleAct(enabled: Boolean): Pair<PetAnimation?, Float> {
    var anim by remember { mutableStateOf(PetAnimation.Idle) }
    var speed by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        val rnd = Random(System.nanoTime())
        anim = PetAnimation.Idle
        speed = 1f
        delay(2200)
        var waveTurn = false
        while (true) {
            if (waveTurn) {
                //acena com calma
                anim = PetAnimation.Waving
                speed = 0.55f
                delay(3000L + rnd.nextLong(800))
            } else {
                //olha para um lado e para o outro
                anim = PetAnimation.LookAround
                speed = 0.62f
                delay(4600L + rnd.nextLong(1400))
            }
            anim = PetAnimation.Idle
            speed = 1f
            delay(4200L + rnd.nextLong(3200))
            waveTurn = !waveTurn || rnd.nextFloat() < 0.25f
        }
    }
    return (if (enabled) anim else null) to speed
}

private val FEET_INSET = 46.dp
private val HEAD_INSET = 40.dp
private const val MODEL_HEIGHT_FRACTION = 0.75f
private const val MODEL_FEET_FRACTION = 0.85f
private const val MODEL_WIDTH_FRACTION = 0.40f

/**
 * Palco do guarda-roupa: parede com luz de estúdio, piso em perspectiva e um pedestal de vidro onde
 * o personagem pisa (com sombra de contato embaixo dos pés).
 */
@Composable
fun WardrobeStage(
    modifier: Modifier = Modifier,
    skin: ByteArray?,
    cape: ByteArray?,
    arm: ArmModel?,
    frozen: Boolean,
    paused: Boolean,
    modelLabel: String?,
    onToggleFrozen: () -> Unit
) {
    val liquid = cryoLiquid
    val shape = RoundedCornerShape(24.dp)
    val ice = CryoGlassColors.Ice
    val aurora = CryoGlassColors.Aurora
    val transition = rememberInfiniteTransition(label = "wardrobeStage")
    //uma única animação lenta (luz do pedestal); parada quando a prévia está pausada
    val time by if (paused) remember { mutableFloatStateOf(0f) } else transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing)),
        label = "t"
    )
    val (animation, speed) = rememberIdleAct(enabled = !frozen && !paused)

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(CryoGlassColors.Navy.copy(alpha = 0.95f), CryoGlassColors.Deep, Color(0xFF02060B))
                )
            )
            .border(1.2.dp, if (liquid) cryoLiquidRim(0.7f) else Brush.linearGradient(listOf(ice.copy(alpha = 0.55f), ice.copy(alpha = 0.06f))), shape)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val feetY = maxHeight - FEET_INSET
            //cenário fixo: gravado uma vez; só a luz do pedestal anda
            Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
                val w = size.width
                val h = size.height
                val cx = w / 2f
                val floor = feetY.toPx()
                val horizon = floor - (h - floor) * 0.9f - 30.dp.toPx()

                //luz de estúdio na parede, atrás do personagem
                drawCircle(
                    safeRadialGradient(listOf(aurora.copy(alpha = 0.30f), ice.copy(alpha = 0.10f), Color.Transparent), center = Offset(cx, h * 0.42f), radius = h * 0.62f),
                    radius = h * 0.62f,
                    center = Offset(cx, h * 0.42f)
                )
                //feixe de cima
                val beam = Path().apply {
                    moveTo(cx - w * 0.06f, 0f)
                    lineTo(cx + w * 0.06f, 0f)
                    lineTo(cx + w * 0.30f, floor)
                    lineTo(cx - w * 0.30f, floor)
                    close()
                }
                drawPath(beam, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), ice.copy(alpha = 0.04f), Color.Transparent), startY = 0f, endY = floor))

                //piso: faixa mais clara e linhas em perspectiva até o horizonte
                val floorTop = horizon.coerceAtLeast(h * 0.55f)
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, ice.copy(alpha = 0.06f), ice.copy(alpha = 0.12f)), startY = floorTop, endY = h),
                    topLeft = Offset(0f, floorTop),
                    size = Size(w, h - floorTop)
                )
                val vanish = Offset(cx, floorTop)
                val lines = 9
                for (i in -lines..lines) {
                    val x = cx + i * w * 0.16f
                    val a = (0.10f - kotlin.math.abs(i) * 0.008f).coerceAtLeast(0.02f)
                    drawLine(ice.copy(alpha = a), vanish, Offset(x, h), 1.dp.toPx())
                }
                var y = floorTop
                var step = 6.dp.toPx()
                while (y < h) {
                    val k = (y - floorTop) / (h - floorTop).coerceAtLeast(1f)
                    drawLine(ice.copy(alpha = 0.05f + 0.07f * k), Offset(0f, y), Offset(w, y), 1.dp.toPx())
                    step *= 1.35f
                    y += step
                }

                //pedestal de vidro
                val rw = (w * 0.30f).coerceAtMost(h * 0.36f)
                val rh = rw * 0.24f
                val thick = 10.dp.toPx()
                drawOval(
                    brush = safeRadialGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent), center = Offset(cx, floor + rh), radius = rw * 1.25f),
                    topLeft = Offset(cx - rw * 1.25f, floor - rh * 0.2f),
                    size = Size(rw * 2.5f, rh * 2.4f)
                )
                drawOval(
                    brush = Brush.verticalGradient(listOf(ice.copy(alpha = 0.50f), aurora.copy(alpha = 0.22f)), startY = floor - rh, endY = floor + rh + thick),
                    topLeft = Offset(cx - rw, floor - rh + thick),
                    size = Size(rw * 2f, rh * 2f)
                )
                drawOval(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.34f), ice.copy(alpha = 0.16f), CryoGlassColors.Deep.copy(alpha = 0.7f)),
                        startY = floor - rh, endY = floor + rh
                    ),
                    topLeft = Offset(cx - rw, floor - rh),
                    size = Size(rw * 2f, rh * 2f)
                )
                drawOval(ice.copy(alpha = 0.40f), Offset(cx - rw * 0.64f, floor - rh * 0.64f), Size(rw * 1.28f, rh * 1.28f), style = Stroke(1.3.dp.toPx()))
                drawOval(Color.White.copy(alpha = 0.6f), Offset(cx - rw, floor - rh), Size(rw * 2f, rh * 2f), style = Stroke(1.6.dp.toPx()))
                //sombra de contato: onde os pés encostam no pedestal
                drawOval(
                    brush = safeRadialGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), center = Offset(cx, floor), radius = rw * 0.42f),
                    topLeft = Offset(cx - rw * 0.42f, floor - rh * 0.34f),
                    size = Size(rw * 0.84f, rh * 0.68f)
                )
            }
            //luz que corre na borda do pedestal: camada própria, o cenário não é redesenhado a cada quadro
            Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
                val w = size.width
                val h = size.height
                val cx = w / 2f
                val floor = feetY.toPx()
                val rw = (w * 0.30f).coerceAtMost(h * 0.36f)
                val rh = rw * 0.24f
                val angle = time * 6.2832f
                val gx = cx + cos(angle) * rw
                val gy = floor + sin(angle) * rh
                val front = (sin(angle) + 1f) / 2f
                drawCircle(
                    safeRadialGradient(listOf(Color.White.copy(alpha = 0.85f * (0.35f + 0.65f * front)), ice.copy(alpha = 0.35f * front), Color.Transparent), center = Offset(gx, gy), radius = 24.dp.toPx()),
                    radius = 24.dp.toPx(),
                    center = Offset(gx, gy)
                )
            }

            //personagem grande, com os pés no centro do pedestal
            val viewSize = ((feetY - HEAD_INSET) / MODEL_HEIGHT_FRACTION).coerceAtMost(maxWidth / MODEL_WIDTH_FRACTION)
            val viewTop = feetY - viewSize * MODEL_FEET_FRACTION
            PetModelView(
                modifier = Modifier
                    .requiredSize(viewSize)
                    .align(Alignment.TopCenter)
                    .offset(y = viewTop + ((viewSize - maxHeight) / 2).coerceAtLeast(0.dp)),
                skin = skin,
                cape = cape,
                arm = arm,
                yaw = Math.toRadians(28.0).toFloat(),
                animation = animation,
                animationSpeed = speed,
                tapReaction = PetTapReaction.Squash,
                gazeEnabled = false,
                //prévia grande: 30 FPS, sem supersampling e 2 threads para não esquentar o celular
                maxFps = 30,
                superSample = 1f,
                threadCap = 2,
                paused = paused,
                crossFadeSeconds = 0.75f
            )
        }

        //etiqueta e botão de pausa (pílulas de vidro)
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StagePill {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (frozen) Color(0xFFFFC46B) else Color(0xFF7CF5A8)))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.cryo_wardrobe_preview).uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp, shadow = null),
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    maxLines = 1
                )
            }
            modelLabel?.let { label ->
                StagePill {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp, shadow = null),
                        fontWeight = FontWeight.Black,
                        color = ice,
                        maxLines = 1
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .height(34.dp)
                .clip(CircleShape)
                .then(
                    if (frozen) Modifier.cryoBackground(cryoGradient())
                    else Modifier.background(Color.White.copy(alpha = 0.08f))
                )
                .border(1.dp, if (frozen) Color.White.copy(alpha = 0.6f) else ice.copy(alpha = 0.6f), CircleShape)
                .clickable(onClick = onToggleFrozen)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                modifier = Modifier.size(16.dp),
                painter = painterResource(if (frozen) R.drawable.ic_play_arrow_filled else R.drawable.ic_pause_filled),
                contentDescription = null,
                tint = if (frozen) CryoGlassColors.Deep else ice
            )
            Text(
                text = stringResource(if (frozen) R.string.cryo_wardrobe_animate else R.string.cryo_wardrobe_freeze),
                style = MaterialTheme.typography.labelMedium.copy(shadow = null),
                fontWeight = FontWeight.Black,
                color = if (frozen) CryoGlassColors.Deep else ice
            )
        }
    }
}

@Composable
private fun StagePill(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
    }
}
