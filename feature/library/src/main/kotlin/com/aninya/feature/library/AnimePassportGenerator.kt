package com.aninya.feature.library

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import com.aninya.core.common.IoDispatcher
import com.aninya.core.model.WatchStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class PassportPosterItem(
    val title: String,
    val posterUrl: String?,
    val score: Int,
)

data class ViewerArchetype(
    val emoji: String,
    val title: String,
    val subtitle: String,
)

/**
 * Генератор фирменной карточки «AniNya Аниме-паспорт» (1080×1920, 9:16 для Telegram и Stories).
 */
@Singleton
class AnimePassportGenerator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun generateShareablePng(
        nickname: String,
        avatarUrl: String?,
        totalTitles: Int,
        totalEpisodes: Int,
        estimatedMinutes: Long,
        averageScore: Float?,
        topGenres: List<GenreStatUi>,
        topPosters: List<PassportPosterItem>,
        archetype: ViewerArchetype,
    ): Uri = withContext(ioDispatcher) {
        val w = 1080
        val h = 1920
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outFile = try {
            val canvas = Canvas(bitmap)

            // 1. Фон: глубокий OLED + космические радиальные свечения
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(
                        Color.parseColor("#090714"),
                        Color.parseColor("#130C24"),
                        Color.parseColor("#0A0D1A"),
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            val glowTop = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.85f, h * 0.12f, 520f,
                    Color.parseColor("#669D6BFF"),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(w * 0.85f, h * 0.12f, 520f, glowTop)

            val glowBottom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.15f, h * 0.86f, 480f,
                    Color.parseColor("#55FF6B9D"),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(w * 0.15f, h * 0.86f, 480f, glowBottom)

            // 2. Шапка бренда
            val badgeRect = RectF(72f, 76f, 420f, 144f)
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2A9D6BFF")
            }
            canvas.drawRoundRect(badgeRect, 34f, 34f, pillPaint)
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = Color.parseColor("#80B892FF")
            }
            canvas.drawRoundRect(badgeRect, 34f, 34f, pillBorder)

            val brandTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E8D8FF")
                textSize = 34f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.08f
            }
            canvas.drawText("ANINYA • ПАСПОРТ", 104f, 122f, brandTextPaint)

            // 3. Аватар + Ник + Архетип
            val avatarCx = 152f
            val avatarCy = 276f
            val avatarRadius = 78f
            val avatarDiameter = (avatarRadius * 2f).toInt()
            val avatarBmp = avatarUrl?.let { downloadBitmap(it, reqWidth = avatarDiameter, reqHeight = avatarDiameter) }
            if (avatarBmp != null) {
                try {
                    drawCircularBitmap(canvas, avatarBmp, avatarCx, avatarCy, avatarRadius)
                } finally {
                    if (!avatarBmp.isRecycled) avatarBmp.recycle()
                }
            } else {
                val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        avatarCx - avatarRadius, avatarCy - avatarRadius,
                        avatarCx + avatarRadius, avatarCy + avatarRadius,
                        Color.parseColor("#9D6BFF"),
                        Color.parseColor("#FF6B9D"),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawCircle(avatarCx, avatarCy, avatarRadius, circlePaint)
                val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 68f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val letter = (nickname.firstOrNull() ?: 'A').uppercaseChar().toString()
                canvas.drawText(letter, avatarCx, avatarCy + 24f, letterPaint)
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f
                color = Color.parseColor("#B892FF")
            }
            canvas.drawCircle(avatarCx, avatarCy, avatarRadius + 4f, ringPaint)

            val headerTextMaxW = w - 264f - 72f
            val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 58f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(truncateText(nickname, namePaint, headerTextMaxW), 264f, 256f, namePaint)

            val archTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C9A8FF")
                textSize = 36f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(
                truncateText("${archetype.emoji} ${archetype.title}", archTitlePaint, headerTextMaxW),
                264f,
                308f,
                archTitlePaint,
            )

            val archSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#A5A1BA")
                textSize = 27f
            }
            canvas.drawText(truncateText(archetype.subtitle, archSubPaint, headerTextMaxW), 264f, 348f, archSubPaint)

            // 4. 2×2 KPI карточки
            val hours = estimatedMinutes / 60L
            val days = estimatedMinutes / (60f * 24f)
            val kpis = listOf(
                Triple("$totalTitles", "Тайтлов в списке", "#9D6BFF"),
                Triple("$totalEpisodes", "Серий просмотрено", "#38BDF8"),
                Triple("${hours} ч", String.format(Locale.US, "≈ %.1f дн. жизни", days), "#F472B6"),
                Triple(averageScore?.let { String.format(Locale.US, "%.1f ★", it) } ?: "—", "Средняя оценка", "#FBBF24"),
            )
            val cardW = 452f
            val cardH = 176f
            val gap = 32f
            val startY = 414f
            kpis.forEachIndexed { idx, (value, label, accentHex) ->
                val col = idx % 2
                val row = idx / 2
                val left = 72f + col * (cardW + gap)
                val top = startY + row * (cardH + gap)
                val rect = RectF(left, top, left + cardW, top + cardH)
                val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#18FFFFFF")
                }
                canvas.drawRoundRect(rect, 34f, 34f, cardBg)
                val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                    color = Color.parseColor("#2AFFFFFF")
                }
                canvas.drawRoundRect(rect, 34f, 34f, border)

                val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor(accentHex)
                    textSize = 64f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                canvas.drawText(value, left + 34f, top + 92f, valPaint)

                val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#D4D0E5")
                    textSize = 28f
                }
                canvas.drawText(label, left + 34f, top + 142f, lblPaint)
            }

            // 5. Топ-3 любимых постеров
            val postersSectionY = 842f
            val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 40f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText("Любимые тайтлы", 72f, postersSectionY, sectionTitlePaint)

            val posterW = 294f
            val posterH = 420f
            val posterGap = 27f
            val posterTop = postersSectionY + 34f
            val displayPosters = topPosters.take(3)
            if (displayPosters.isEmpty()) {
                val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#8E8AA3")
                    textSize = 30f
                }
                canvas.drawText(
                    truncateText("Оцени тайтлы в библиотеке, чтобы они появились здесь", emptyPaint, w - 144f),
                    72f,
                    posterTop + 70f,
                    emptyPaint,
                )
            } else {
                displayPosters.forEachIndexed { idx, item ->
                    val left = 72f + idx * (posterW + posterGap)
                    val rect = RectF(left, posterTop, left + posterW, posterTop + posterH)
                    val bmp = item.posterUrl?.let {
                        downloadBitmap(it, reqWidth = posterW.toInt(), reqHeight = posterH.toInt())
                    }
                    if (bmp != null) {
                        try {
                            drawRoundedCenterCropBitmap(canvas, bmp, rect, 28f)
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    } else {
                        val ph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#242038") }
                        canvas.drawRoundRect(rect, 28f, 28f, ph)
                    }
                    // Градиент снизу под название
                    val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = LinearGradient(
                            left, posterTop + posterH * 0.55f, left, posterTop + posterH,
                            Color.TRANSPARENT, Color.parseColor("#E6000000"),
                            Shader.TileMode.CLAMP,
                        )
                    }
                    val clipPath = Path().apply { addRoundRect(rect, 28f, 28f, Path.Direction.CW) }
                    canvas.save()
                    canvas.clipPath(clipPath)
                    canvas.drawRect(rect, scrim)
                    canvas.restore()

                    // Ранг #1/#2/#3
                    val rankRect = RectF(left + 16f, posterTop + 16f, left + 96f, posterTop + 62f)
                    val rankBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC0D0A1A") }
                    canvas.drawRoundRect(rankRect, 14f, 14f, rankBg)
                    val rankTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FBBF24")
                        textSize = 26f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val badgeStr = if (item.score > 0) "★${item.score}" else "#${idx + 1}"
                    canvas.drawText(badgeStr, left + 28f, posterTop + 48f, rankTxt)

                    val pTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = 25f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    canvas.drawText(
                        truncateText(item.title, pTitlePaint, posterW - 28f),
                        left + 14f,
                        posterTop + posterH - 22f,
                        pTitlePaint,
                    )
                }
            }

            // 6. Топ-5 любимых жанров (скрываем заголовок, если жанров нет)
            val displayGenres = topGenres.take(5)
            if (displayGenres.isNotEmpty()) {
                val genresY = 1384f
                canvas.drawText("Любимые жанры", 72f, genresY, sectionTitlePaint)
                displayGenres.forEachIndexed { idx, g ->
                    val y = genresY + 56f + idx * 78f
                    val gLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#EFEAFD")
                        textSize = 30f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    canvas.drawText(truncateText(g.genre, gLabelPaint, w - 240f), 72f, y, gLabelPaint)

                    val gCountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#B892FF")
                        textSize = 28f
                        textAlign = Paint.Align.RIGHT
                    }
                    canvas.drawText("${g.count}", w - 72f, y, gCountPaint)

                    val barTop = y + 16f
                    val barRect = RectF(72f, barTop, w - 72f, barTop + 18f)
                    val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#24FFFFFF") }
                    canvas.drawRoundRect(barRect, 9f, 9f, trackPaint)

                    val fillW = ((w - 144f) * g.share.coerceIn(0.08f, 1f))
                    val fillRect = RectF(72f, barTop, 72f + fillW, barTop + 18f)
                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = LinearGradient(
                            72f, barTop, 72f + fillW, barTop,
                            Color.parseColor("#9D6BFF"),
                            Color.parseColor("#FF6B9D"),
                            Shader.TileMode.CLAMP,
                        )
                    }
                    canvas.drawRoundRect(fillRect, 9f, 9f, fillPaint)
                }
            }

            // 7. Нижний брендинг
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8A85A0")
                textSize = 28f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("AniNya • Open-Source Anime Client", w / 2f, h - 64f, footerPaint)

            // Сохраняем PNG в cache/shared/
            val outDir = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(outDir, "aninya_passport.png")
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            file
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile,
        )
    }

    private fun downloadBitmap(
        url: String,
        reqWidth: Int,
        reqHeight: Int,
    ): Bitmap? = runCatching {
        val req = Request.Builder().url(url).get().build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val bytes = resp.body.bytes()
            if (bytes.isEmpty()) return@use null
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds, reqWidth, reqHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
        }
    }.getOrNull()

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        val height = options.outHeight
        val width = options.outWidth
        val targetW = reqWidth.coerceAtLeast(1)
        val targetH = reqHeight.coerceAtLeast(1)
        var inSampleSize = 1
        if (height > targetH || width > targetW) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (
                halfHeight / inSampleSize >= targetH &&
                halfWidth / inSampleSize >= targetW
            ) {
                inSampleSize *= 2
            }
        }
        while (width / inSampleSize > 2048 || height / inSampleSize > 2048) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun drawCircularBitmap(canvas: Canvas, src: Bitmap, cx: Float, cy: Float, radius: Float) {
        val path = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        val dst = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.save()
        canvas.clipPath(path)
        drawCenterCrop(canvas, src, dst)
        canvas.restore()
    }

    private fun drawRoundedCenterCropBitmap(canvas: Canvas, src: Bitmap, dst: RectF, radius: Float) {
        val path = Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(path)
        drawCenterCrop(canvas, src, dst)
        canvas.restore()
    }

    private fun drawCenterCrop(canvas: Canvas, src: Bitmap, dst: RectF) {
        val srcRatio = src.width.toFloat() / src.height.toFloat().coerceAtLeast(1f)
        val dstRatio = dst.width() / dst.height().coerceAtLeast(1f)
        val srcRect = if (srcRatio > dstRatio) {
            val newW = (src.height * dstRatio).toInt()
            val left = (src.width - newW) / 2
            android.graphics.Rect(left, 0, left + newW, src.height)
        } else {
            val newH = (src.width / dstRatio).toInt()
            val top = (src.height - newH) / 2
            android.graphics.Rect(0, top, src.width, top + newH)
        }
        canvas.drawBitmap(src, srcRect, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }

    private fun truncateText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        if (end > 1 && Character.isHighSurrogate(text[end - 1])) {
            end--
        }
        return text.substring(0, end).trimEnd() + "…"
    }

    companion object {
        fun computeArchetype(
            totalEpisodes: Int,
            averageScore: Float?,
            topGenre: String?,
            countsByStatus: Map<WatchStatus, Int>,
        ): ViewerArchetype {
            val planned = countsByStatus[WatchStatus.PLANNED] ?: 0
            val watching = countsByStatus[WatchStatus.WATCHING] ?: 0
            val completed = countsByStatus[WatchStatus.COMPLETED] ?: 0
            return when {
                totalEpisodes >= 1000 -> ViewerArchetype("⚡", appText(TextRes.string.aninya_marathon_legend), appText(TextRes.string.aninya_more_than_1_000_episodes_watched))
                averageScore != null && averageScore >= 8.7f && completed >= 5 ->
                    ViewerArchetype("👑", appText(TextRes.string.aninya_masterpiece_collector), appText(TextRes.string.aninya_only_the_best_rated_9))
                averageScore != null && averageScore <= 6.5f && completed >= 5 ->
                    ViewerArchetype("🧐", appText(TextRes.string.aninya_tough_critic), appText(TextRes.string.aninya_does_not_give_out_tens_easily))
                planned > completed * 2 && planned >= 10 ->
                    ViewerArchetype("📚", appText(TextRes.string.aninya_backlog_keeper), appText(TextRes.string.aninya_more_planned_than_watched))
                watching >= 8 ->
                    ViewerArchetype("📡", appText(TextRes.string.aninya_seasonal_fan), appText(TextRes.string.aninya_keeps_up_with_this_season))
                topGenre != null ->
                    ViewerArchetype("✨", appText(TextRes.string.aninya_fan, topGenre), appText(TextRes.string.aninya_your_most_popular_genre))
                else ->
                    ViewerArchetype("🌸", appText(TextRes.string.aninya_aninya_explorer), appText(TextRes.string.aninya_your_watch_history_is_just_beginning))
            }
        }
    }
}
