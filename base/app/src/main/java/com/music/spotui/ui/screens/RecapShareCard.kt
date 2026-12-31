/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.bumptech.glide.Glide
import com.music.spotui.data.local.ListenHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Portrait 9:16 recap image, rendered locally and shared through Android's chooser. */
object RecapShareCard {
    suspend fun share(context: Context, title: String, range: String, recap: ListenHistory.Recap) {
        val file = withContext(Dispatchers.IO) { renderToFile(context.applicationContext, title, range, recap) } ?: return
        withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Share your Ensemble recap")
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }
    }

    private fun renderToFile(context: Context, title: String, range: String, recap: ListenHistory.Recap): File? =
        runCatching {
            val artUrl = recap.topTracks.firstOrNull()?.cover?.takeIf(String::isNotBlank)
                ?: recap.topArtists.firstOrNull()?.cover?.takeIf(String::isNotBlank)
            val art = artUrl?.let { url ->
                runCatching {
                    val target = Glide.with(context).asBitmap().load(url).submit(820, 820)
                    try { target.get(5, TimeUnit.SECONDS) } finally { Glide.with(context).clear(target) }
                }.getOrNull()
            }
            val width = 1080
            val height = 1920
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(Color.rgb(56, 25, 86), Color.rgb(20, 15, 33), Color.rgb(8, 8, 13)), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
            paint.color = Color.argb(34, 198, 149, 255)
            canvas.drawCircle(880f, 300f, 460f, paint)

            paint.color = Color.rgb(207, 181, 255)
            paint.textSize = 34f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.letterSpacing = 0.11f
            canvas.drawText("ENSEMBLE · LISTENING RECAP", 82f, 126f, paint)
            paint.letterSpacing = 0f
            paint.color = Color.WHITE
            paint.textSize = 78f
            canvas.drawText(title.take(24), 82f, 232f, paint)
            paint.color = Color.rgb(198, 186, 216)
            paint.textSize = 38f
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(range.take(36), 82f, 300f, paint)

            val artBox = RectF(82f, 385f, 998f, 1210f)
            if (art != null) {
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(artBox, 48f, 48f, Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawBitmap(art, null, artBox, paint)
                canvas.restoreToCount(save)
                art.recycle()
            } else {
                paint.color = Color.rgb(65, 42, 94)
                canvas.drawRoundRect(artBox, 48f, 48f, paint)
                paint.color = Color.rgb(207, 181, 255)
                paint.textSize = 70f
                canvas.drawText("A YEAR IN SOUND", 140f, 820f, paint)
            }
            paint.shader = LinearGradient(0f, 950f, 0f, 1210f,
                intArrayOf(Color.TRANSPARENT, Color.argb(210, 8, 8, 13)), null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(artBox, 48f, 48f, paint)
            paint.shader = null

            val featuredTrack = recap.topTracks.firstOrNull()
            if (featuredTrack != null) {
                paint.color = Color.WHITE
                paint.textSize = 42f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText(featuredTrack.name.take(30), 82f, 1280f, paint)
                paint.color = Color.rgb(198, 186, 216)
                paint.textSize = 28f
                paint.typeface = Typeface.DEFAULT
                canvas.drawText(featuredTrack.subtitle.take(36), 82f, 1322f, paint)
            }
            paint.color = Color.WHITE
            paint.textSize = 66f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val listeningLabel = if (recap.minutes >= 60) "${recap.minutes / 60}h ${recap.minutes % 60}m listened" else "${recap.minutes} minutes listened"
            canvas.drawText(listeningLabel, 82f, 1410f, paint)
            paint.color = Color.rgb(198, 186, 216)
            paint.textSize = 34f
            paint.typeface = Typeface.DEFAULT
            canvas.drawText("${recap.listens} qualifying plays  ·  ${recap.uniqueTracks} tracks", 82f, 1470f, paint)

            val firstArtist = recap.topArtists.firstOrNull()
            if (firstArtist != null) {
                paint.color = Color.rgb(207, 181, 255)
                paint.textSize = 30f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText("MOST-PLAYED ARTIST", 82f, 1540f, paint)
                paint.color = Color.WHITE
                paint.textSize = 58f
                canvas.drawText(firstArtist.name.take(28), 82f, 1610f, paint)
                paint.color = Color.rgb(198, 186, 216)
                paint.textSize = 32f
                paint.typeface = Typeface.DEFAULT
                canvas.drawText("${firstArtist.count} plays · ${firstArtist.minutes} minutes", 82f, 1665f, paint)
            }
            paint.color = Color.argb(210, 255, 255, 255)
            paint.textSize = 34f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Ensemble", width / 2f, 1810f, paint)
            paint.textAlign = Paint.Align.LEFT

            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            File(dir, "ensemble_recap_${System.currentTimeMillis()}.png").also { out ->
                out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }.getOrNull()
}
