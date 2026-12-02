package com.russoviller.cryogenic.ui.preview

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.russoviller.cryogenic.ui.components.CutsceneScene
import com.russoviller.cryogenic.ui.components.PlayerModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class Cutscene3DRender {
    @Test
    fun frames() {
        val skin = File("src/main/assets/skin/steve.png").readBytes()
        val scene = CutsceneScene(PlayerModel.from(skin, skin, null))
        val dir = File(System.getProperty("cryo.previewDir") ?: "/tmp").apply { mkdirs() }
        val w = 1200; val h = 540
        for (t in listOf(2.4f, 3.0f, 3.9f, 4.5f, 4.9f, 5.4f, 6.2f, 7.0f, 7.35f)) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            c.drawColor(0xFF02040A.toInt())
            CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(w.toFloat(), h.toFloat())) {
                scene.draw(this, t, 7.4f, 1f, Color(0xFF9FD8FF), Color(0xFFC9A6FF)) { o, r ->
                    drawCircle(Color.White, r, o)
                }
                val imp = scene.impactOnScreen(size, 7.4f)
                drawCircle(Color.Red, 4f, imp)
            }
            File(dir, "cut_%.2f.png".format(t)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
