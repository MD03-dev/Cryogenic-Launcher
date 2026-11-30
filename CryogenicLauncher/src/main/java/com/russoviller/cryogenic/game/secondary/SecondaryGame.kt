/*
 * Cryogenic Launcher (unofficial modified version of Zalith Launcher 2)
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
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

package com.russoviller.cryogenic.game.secondary

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.russoviller.cryogenic.bridge.CURSOR_DISABLED
import com.russoviller.cryogenic.bridge.CURSOR_ENABLED
import com.russoviller.cryogenic.bridge.LoggerBridge
import com.russoviller.cryogenic.bridge.ZLBridgeStates
import com.russoviller.cryogenic.game.account.Account
import com.russoviller.cryogenic.game.launch.LaunchConfig
import com.russoviller.cryogenic.game.version.installed.Version
import com.russoviller.cryogenic.game.version.installed.utils.isLowerVer
import org.lwjgl.glfw.CallbackBridge

/**
 * Versão Secundária: um segundo Minecraft, de outra versão instalada, rodando numa janela flutuante
 * por cima do jogo principal.
 *
 * O jogo secundário roda no processo `:game2` ([SecondaryGameService]) com a própria JVM; ele desenha
 * numa superfície que pertence à janela do jogo principal (um TextureView abaixo do HUD) e recebe a
 * entrada do HUD/touch quando ela é alternada para ele (ver [CallbackBridge.InputRedirect]).
 */
object SecondaryGame {
    //transações: processo do jogo principal -> :game2
    internal const val TX_START = IBinder.FIRST_CALL_TRANSACTION
    internal const val TX_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 1
    internal const val TX_RESIZE = IBinder.FIRST_CALL_TRANSACTION + 2
    internal const val TX_STOP = IBinder.FIRST_CALL_TRANSACTION + 3
    internal const val TX_FOCUS = IBinder.FIRST_CALL_TRANSACTION + 4
    internal const val TX_CURSOR = IBinder.FIRST_CALL_TRANSACTION + 10
    internal const val TX_KEY = IBinder.FIRST_CALL_TRANSACTION + 11
    internal const val TX_CHAR = IBinder.FIRST_CALL_TRANSACTION + 12
    internal const val TX_MOUSE = IBinder.FIRST_CALL_TRANSACTION + 13
    internal const val TX_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 14
    internal const val TX_RESET = IBinder.FIRST_CALL_TRANSACTION + 15

    //respostas: :game2 -> processo do jogo principal
    internal const val CB_GRAB = IBinder.FIRST_CALL_TRANSACTION
    internal const val CB_RENDERING = IBinder.FIRST_CALL_TRANSACTION + 1
    internal const val CB_EXIT = IBinder.FIRST_CALL_TRANSACTION + 2

    const val RAM_DEFAULT = 1250
    const val RAM_MIN = 1024

    /** Versões que abrem a janela pelo SDL (MC 26.3+) precisam de uma Activity própria: não rodam na janela flutuante. */
    private const val SDL_WINDOW_VERSION = "26.3"

    /** Tamanho comercial da RAM do aparelho em GB (12, 16, 24...), a partir da memória total que o sistema informa. */
    fun deviceRamClassGb(totalBytes: Long): Int {
        val gib = totalBytes / (1024.0 * 1024.0 * 1024.0)
        val classes = intArrayOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32, 48, 64)
        return classes.firstOrNull { gib <= it } ?: classes.last()
    }

    /** A opção só existe em aparelhos de 12 GB de RAM ou mais. */
    fun isSupported(totalBytes: Long): Boolean = deviceRamClassGb(totalBytes) >= 12

    /** Máximo de RAM da versão secundária: 1500 MB (12 GB), 2048 MB (16 GB), 3500 MB (24 GB ou mais). */
    fun maxRamMb(totalBytes: Long): Int = when (deviceRamClassGb(totalBytes)) {
        in 0 until 12 -> 0
        in 12 until 16 -> 1500
        in 16 until 24 -> 2048
        else -> 3500
    }

    fun clampRam(value: Int, totalBytes: Long): Int = value.coerceIn(RAM_MIN, maxRamMb(totalBytes).coerceAtLeast(RAM_MIN))

    /** A versão abre a janela pelo SDL (MC 26.3 ou mais nova)? */
    fun usesSdlWindow(version: Version): Boolean {
        val mc = runCatching { version.getVersionInfo()?.minecraftVersion }.getOrNull() ?: return false
        return runCatching { !mc.isLowerVer(SDL_WINDOW_VERSION) }.getOrDefault(false)
    }

    // ---------------------------------------------------------------- estado (processo do jogo principal)

    enum class Phase { IDLE, STARTING, RUNNING }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var versionName by mutableStateOf<String?>(null)
        private set
    /** HUD/touch controlando o jogo da janela flutuante. */
    var hudOnSecondary by mutableStateOf(false)
        private set
    /** Mensagem do último encerramento com erro (código de saída). */
    var lastExitCode by mutableStateOf<Int?>(null)
        private set

    /** Janela flutuante em pixels da tela (null = posição padrão ainda não calculada). */
    var windowRect by mutableStateOf<Rect?>(null)

    /** Conta e versão do jogo principal (a secundária usa a mesma conta e outra versão). */
    var mainAccount: Account? = null

    /** Botão "Alternar HUD": posição e se está escondido na borda. */
    var toggleX by mutableFloatStateOf(Float.NaN)
    var toggleY by mutableFloatStateOf(Float.NaN)
    var toggleHidden by mutableStateOf(false)
    var toggleHiddenRight by mutableStateOf(true)

    @Volatile private var secondaryGrabbing = false
    @Volatile private var remote: IBinder? = null
    private var connection: ServiceConnection? = null
    private var appContext: Context? = null
    private var pendingStart: (() -> Unit)? = null
    private var surface: Surface? = null
    private var surfaceW = 0
    private var surfaceH = 0
    @Volatile private var screenW = 1
    @Volatile private var screenH = 1
    private var secMouseX = 0f
    private var secMouseY = 0f

    /** Tamanho da tela (px) usado para levar o toque do jogo principal à janela flutuante. */
    fun setScreenSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            screenW = width
            screenH = height
        }
    }

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            when (code) {
                CB_GRAB -> {
                    val grab = data.readInt() != 0
                    post {
                        secondaryGrabbing = grab
                        if (hudOnSecondary) ZLBridgeStates.changeCursorMode(if (grab) CURSOR_DISABLED else CURSOR_ENABLED)
                    }
                }
                CB_RENDERING -> post { if (phase == Phase.STARTING) phase = Phase.RUNNING }
                CB_EXIT -> {
                    val exitCode = data.readInt()
                    post {
                        if (phase != Phase.IDLE && exitCode != 0) {
                            appContext?.let { ctx ->
                                android.widget.Toast.makeText(
                                    ctx,
                                    ctx.getString(com.russoviller.cryogenic.R.string.cryo_secondary_exited, exitCode),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        if (phase != Phase.IDLE) lastExitCode = exitCode.takeIf { it != 0 }
                        cleanup()
                    }
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }
    }

    private val deathRecipient = IBinder.DeathRecipient { post { if (phase != Phase.IDLE) cleanup() } }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun post(block: () -> Unit) = mainHandler.post(block)

    /**
     * Abre o jogo secundário. A janela (e a superfície) aparece logo; a JVM começa quando a superfície
     * e o serviço estiverem prontos.
     */
    fun start(context: Context, version: Version, account: Account, ramMb: Int, rendererId: String) {
        if (phase != Phase.IDLE) return
        val app = context.applicationContext
        appContext = app
        lastExitCode = null
        versionName = version.getVersionName()
        secondaryGrabbing = false
        phase = Phase.STARTING
        val config = LaunchConfig(version, account)
        pendingStart = {
            val binder = remote
            val target = surface
            if (binder != null && target != null && surfaceW > 0 && surfaceH > 0) {
                pendingStart = null
                transact(binder, TX_START, oneway = true) { p ->
                    p.writeInt(1)
                    target.writeToParcel(p, 0)
                    p.writeParcelable(config, 0)
                    p.writeInt(ramMb)
                    p.writeString(rendererId)
                    p.writeInt(surfaceW)
                    p.writeInt(surfaceH)
                    p.writeStrongBinder(callback)
                }
                LoggerBridge.append("CryogenicLauncher: secondary game requested (${version.getVersionName()}, ${ramMb}MB, renderer=$rendererId)")
            }
        }
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                remote = service
                runCatching { service?.linkToDeath(deathRecipient, 0) }
                pendingStart?.invoke()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                post { if (phase != Phase.IDLE) cleanup() }
            }
        }
        connection = conn
        val ok = runCatching {
            app.bindService(
                Intent(app, SecondaryGameService::class.java),
                conn,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
            )
        }.getOrDefault(false)
        if (!ok) cleanup()
    }

    /** Encerra o jogo secundário (o processo :game2 é finalizado). */
    fun stop() {
        if (phase == Phase.IDLE) return
        remote?.let { binder -> transact(binder, TX_STOP, oneway = true) {} }
        cleanup()
    }

    private fun cleanup() {
        if (hudOnSecondary) switchHud(false)
        pendingStart = null
        remote?.let { runCatching { it.unlinkToDeath(deathRecipient, 0) } }
        remote = null
        connection?.let { conn -> runCatching { appContext?.unbindService(conn) } }
        connection = null
        phase = Phase.IDLE
        versionName = null
    }

    // ---------------------------------------------------------------- superfície da janela

    fun onSurfaceAvailable(newSurface: Surface, width: Int, height: Int) {
        val replaced = surface != null
        surface = newSurface
        surfaceW = width
        surfaceH = height
        val binder = remote
        if (pendingStart != null) {
            pendingStart?.invoke()
        } else if (binder != null && phase != Phase.IDLE && replaced) {
            //superfície recriada (ex.: voltou do segundo plano): o jogo secundário passa a desenhar nela
            transact(binder, TX_SURFACE, oneway = true) { p ->
                p.writeInt(1)
                newSurface.writeToParcel(p, 0)
                p.writeInt(width)
                p.writeInt(height)
            }
        }
    }

    fun onSurfaceSizeChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || (width == surfaceW && height == surfaceH)) return
        surfaceW = width
        surfaceH = height
        remote?.let { binder ->
            transact(binder, TX_RESIZE, oneway = true) { p ->
                p.writeInt(width)
                p.writeInt(height)
            }
        }
    }

    fun onSurfaceDestroyed() {
        //mantém a referência como "já existiu": a próxima superfície é reenviada ao :game2
        surface?.release()
    }

    /** Foco da janela do jogo principal (o secundário pausa junto quando o app sai da tela). */
    fun setFocused(focused: Boolean) {
        remote?.let { binder -> transact(binder, TX_FOCUS, oneway = true) { it.writeInt(if (focused) 1 else 0) } }
    }

    // ---------------------------------------------------------------- HUD alternável

    fun toggleHud() = switchHud(!hudOnSecondary)

    fun switchHud(value: Boolean) {
        if (value == hudOnSecondary) return
        if (value && phase == Phase.IDLE) return
        //solta teclas/botões presos no jogo que está deixando de receber o HUD
        CallbackBridge.resetInputState()
        if (value) {
            secMouseX = (surfaceW / 2f)
            secMouseY = (surfaceH / 2f)
            CallbackBridge.setInputRedirect(redirect)
            ZLBridgeStates.changeCursorMode(if (secondaryGrabbing) CURSOR_DISABLED else CURSOR_ENABLED)
        } else {
            CallbackBridge.setInputRedirect(null)
            ZLBridgeStates.changeCursorMode(if (CallbackBridge.isLocalGrabbing()) CURSOR_DISABLED else CURSOR_ENABLED)
        }
        hudOnSecondary = value
    }

    /** Leva um ponto do jogo principal (coordenadas da janela dele) para dentro da janela flutuante. */
    private fun mapToSecondary(mainX: Float, mainY: Float): Pair<Float, Float> {
        val rect = windowRect
        val mainW = CallbackBridge.windowWidth.takeIf { it > 0 } ?: screenW
        val mainH = CallbackBridge.windowHeight.takeIf { it > 0 } ?: screenH
        if (rect == null || rect.width <= 0f || rect.height <= 0f || surfaceW <= 0 || surfaceH <= 0) {
            return mainX to mainY
        }
        val sx = mainX / mainW * screenW
        val sy = mainY / mainH * screenH
        val lx = ((sx - rect.left) / rect.width).coerceIn(0f, 1f) * surfaceW
        val ly = ((sy - rect.top) / rect.height).coerceIn(0f, 1f) * surfaceH
        return lx to ly
    }

    private fun sendCursor(x: Float, y: Float) {
        val binder = remote ?: return
        transact(binder, TX_CURSOR, oneway = true) { p ->
            p.writeFloat(x)
            p.writeFloat(y)
        }
    }

    private val redirect = object : CallbackBridge.InputRedirect {
        override fun cursorPos(mainX: Float, mainY: Float) {
            val (x, y) = mapToSecondary(mainX, mainY)
            secMouseX = x
            secMouseY = y
            sendCursor(x, y)
        }

        override fun cursorDelta(dx: Float, dy: Float) {
            //câmera: o movimento vale em pixels, como num mouse; a posição absoluta só precisa andar junto
            secMouseX += dx
            secMouseY += dy
            sendCursor(secMouseX, secMouseY)
        }

        override fun key(keycode: Int, keychar: Char, scancode: Int, modifiers: Int, isDown: Boolean) {
            val binder = remote ?: return
            transact(binder, TX_KEY, oneway = true) { p ->
                p.writeInt(keycode)
                p.writeInt(keychar.code)
                p.writeInt(scancode)
                p.writeInt(modifiers)
                p.writeInt(if (isDown) 1 else 0)
            }
        }

        override fun character(keychar: Char, modifiers: Int) {
            val binder = remote ?: return
            transact(binder, TX_CHAR, oneway = true) { p ->
                p.writeInt(keychar.code)
                p.writeInt(modifiers)
            }
        }

        override fun mouseButton(button: Int, modifiers: Int, isDown: Boolean) {
            val binder = remote ?: return
            transact(binder, TX_MOUSE, oneway = true) { p ->
                p.writeInt(button)
                p.writeInt(modifiers)
                p.writeInt(if (isDown) 1 else 0)
            }
        }

        override fun scroll(xoffset: Double, yoffset: Double) {
            val binder = remote ?: return
            transact(binder, TX_SCROLL, oneway = true) { p ->
                p.writeDouble(xoffset)
                p.writeDouble(yoffset)
            }
        }

        override fun resetInput() {
            val binder = remote ?: return
            transact(binder, TX_RESET, oneway = true) {}
        }

        override fun isGrabbing(): Boolean = secondaryGrabbing
    }

    private inline fun transact(binder: IBinder, code: Int, oneway: Boolean, write: (Parcel) -> Unit) {
        val data = Parcel.obtain()
        try {
            write(data)
            binder.transact(code, data, null, if (oneway) IBinder.FLAG_ONEWAY else 0)
        } catch (_: Exception) {
            //processo :game2 morreu: o DeathRecipient limpa o estado
        } finally {
            data.recycle()
        }
    }
}
