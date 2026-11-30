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

package com.russoviller.cryogenic.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.offset
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dois cartões lado a lado que trocam de lugar: segurar um deles (0,35 s) o levanta, arrastar
 * para o outro lado mostra o outro cartão abrindo espaço, e ao soltar ele assenta no lugar novo
 * balançando como gelatina. A ordem escolhida é salva por quem usa ([swapped] / [onSwap]).
 *
 * @param weightFirst peso do cartão [first] (a largura acompanha o cartão quando ele troca de lado)
 */
@Composable
fun SwappablePair(
    modifier: Modifier = Modifier,
    swapped: Boolean,
    onSwap: (Boolean) -> Unit,
    weightFirst: Float = 1f,
    weightSecond: Float = 1f,
    gap: Dp = 14.dp,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentSwapped by rememberUpdatedState(swapped)
    val currentOnSwap by rememberUpdatedState(onSwap)

    BoxWithConstraints(modifier = modifier) {
        val total = constraints.maxWidth.toFloat()
        val gapPx = with(density) { gap.toPx() }
        val usable = (total - gapPx).coerceAtLeast(0f)
        val sum = (weightFirst + weightSecond).coerceAtLeast(0.001f)
        val widths = floatArrayOf(usable * weightFirst / sum, usable * weightSecond / sum)

        //qual cartão está sendo segurado (-1 = nenhum) e se ele já passou do meio
        var held by remember { mutableStateOf(-1) }
        //cartão que acabou de ser solto: a posição base pula para o lugar novo e só o deslocamento anima
        var settling by remember { mutableStateOf(-1) }
        var crossed by remember { mutableStateOf(false) }
        val drag = remember { arrayOf(Animatable(0f), Animatable(0f)) }

        //posições de cada cartão para uma ordem: o que vem primeiro começa em 0
        fun slotX(card: Int, order: Boolean): Float {
            val firstCard = if (order) 1 else 0
            return if (card == firstCard) 0f else widths[firstCard] + gapPx
        }

        //ordem mostrada: enquanto arrasta e já passou do meio, o outro cartão abre espaço
        val shownOrder = if (held >= 0 && crossed) !swapped else swapped
        val springSpec = spring<Float>(dampingRatio = 0.62f, stiffness = 380f)
        val x0 by animateFloatAsState(slotX(0, shownOrder), if (held == 0 || settling == 0) tween(0) else springSpec, label = "x0")
        val x1 by animateFloatAsState(slotX(1, shownOrder), if (held == 1 || settling == 1) tween(0) else springSpec, label = "x1")
        val lift0 by animateFloatAsState(if (held == 0) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 420f), label = "lift0")
        val lift1 by animateFloatAsState(if (held == 1) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 420f), label = "lift1")

        for (card in 0..1) {
            val x = if (card == 0) x0 else x1
            val lift = if (card == 0) lift0 else lift1
            val dx = drag[card]
            Box(
                modifier = Modifier
                    .zIndex(if (held == card || dx.isRunning) 5f else 0f)
                    .offset { IntOffset((x + dx.value).roundToInt(), 0) }
                    .width(with(density) { widths[card].toDp() })
                    .fillMaxHeight()
                    .graphicsLayer {
                        //levantar: cresce, sobe um pouco e ganha sombra
                        val s = 1f + 0.035f * lift
                        translationY = -6.dp.toPx() * lift
                        //gelatina ao assentar: estica na direção do movimento
                        val v = (dx.velocity / (total.coerceAtLeast(1f) * 3f)).coerceIn(-0.07f, 0.07f)
                        val stretch = if (held == card) 0f else abs(v)
                        scaleX = s + stretch
                        scaleY = s - stretch * 0.6f
                        transformOrigin = TransformOrigin(if (v > 0f) 0f else 1f, 0.5f)
                        shadowElevation = 22.dp.toPx() * lift.coerceIn(0f, 1f)
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
                        clip = false
                    }
                    .pointerInput(card, total) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            //segurar parado: assim rolagens e toques nos botões continuam normais
                            var cancelled = false
                            withTimeoutOrNull(350L) {
                                while (!cancelled) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id }
                                    if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop) {
                                        cancelled = true
                                    }
                                }
                            }
                            if (cancelled) return@awaitEachGesture
                            held = card
                            crossed = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val order = currentSwapped
                            val base = slotX(card, order)
                            var offset = 0f
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    ch.consume()
                                    break
                                }
                                offset = (offset + ch.positionChange().x).coerceIn(-base, total - widths[card] - base)
                                ev.changes.forEach { it.consume() }
                                scope.launch { drag[card].snapTo(offset) }
                                //passou do meio da área: o outro cartão abre espaço
                                val center = base + offset + widths[card] / 2f
                                val nowCrossed = if (base == 0f) center > total / 2f else center < total / 2f
                                if (nowCrossed != crossed) {
                                    crossed = nowCrossed
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                            val swap = crossed
                            val newOrder = if (swap) !order else order
                            val visual = base + offset
                            val target = slotX(card, newOrder)
                            settling = card
                            scope.launch {
                                //continua de onde foi solto e assenta no lugar novo, balançando
                                drag[card].snapTo(visual - target)
                                held = -1
                                crossed = false
                                if (swap) currentOnSwap(newOrder)
                                drag[card].animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 260f))
                                settling = -1
                            }
                        }
                    }
            ) {
                if (card == 0) first(Modifier.fillMaxSize()) else second(Modifier.fillMaxSize())
            }
        }
    }
}
