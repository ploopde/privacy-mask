package com.privacy.automask

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

object ImageMaskRenderer {

    private val avatarStickers = listOf("🐱", "🐶", "🐰", "🐼", "🐻", "🦊", "🌸", "✨", "🙈", "🍓")
    private val pastelColors = listOf(
        Color.parseColor("#FFE4EC"),
        Color.parseColor("#E6F4FF"),
        Color.parseColor("#FFF4D6"),
        Color.parseColor("#EAF8E6"),
        Color.parseColor("#F1E8FF")
    )

    fun render(
        source: Bitmap,
        regions: List<MaskRegion>,
        style: MaskStyle
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)

        regions.filter { it.enabled }.forEachIndexed { idx, region ->
            val r = Rect(
                region.rect.left.coerceIn(0, out.width),
                region.rect.top.coerceIn(0, out.height),
                region.rect.right.coerceIn(0, out.width),
                region.rect.bottom.coerceIn(0, out.height)
            )
            if (r.width() <= 2 || r.height() <= 2) return@forEachIndexed

            when (style) {
                MaskStyle.MOSAIC -> drawMosaic(source, canvas, r)
                MaskStyle.BLUR -> drawSoftBlur(source, canvas, r)
                MaskStyle.STICKER -> drawCuteSticker(canvas, r, region.category, idx)
            }
        }
        return out
    }

    private fun drawMosaic(src: Bitmap, canvas: Canvas, r: Rect) {
        val crop = Bitmap.createBitmap(src, r.left, r.top, r.width(), r.height())
        val block = max(10, min(r.width(), r.height()) / 5)
        val tinyW = max(2, r.width() / block)
        val tinyH = max(2, r.height() / block)

        val tiny = Bitmap.createScaledBitmap(crop, tinyW, tinyH, false)
        val paint = Paint().apply { isFilterBitmap = false }
        canvas.drawBitmap(tiny, null, r, paint)

        tiny.recycle()
        crop.recycle()
    }

    private fun drawSoftBlur(src: Bitmap, canvas: Canvas, r: Rect) {
        val crop = Bitmap.createBitmap(src, r.left, r.top, r.width(), r.height())
        val midW = max(3, r.width() / 12)
        val midH = max(3, r.height() / 12)

        val step1 = Bitmap.createScaledBitmap(crop, midW, midH, true)
        val step2 = Bitmap.createScaledBitmap(step1, max(2, midW / 2), max(2, midH / 2), true)
        val smooth = Bitmap.createScaledBitmap(step2, r.width(), r.height(), true)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(smooth, null, r, paint)

        val frostPaint = Paint().apply {
            color = Color.argb(65, 255, 255, 255)
        }
        val radius = min(r.width(), r.height()) * 0.2f
        canvas.drawRoundRect(RectF(r), radius, radius, frostPaint)

        step1.recycle()
        step2.recycle()
        smooth.recycle()
        crop.recycle()
    }

    private fun drawCuteSticker(
        canvas: Canvas,
        r: Rect,
        category: MaskCategory,
        index: Int
    ) {
        val rf = RectF(r)
        val radius = min(rf.width(), rf.height()) * 0.3f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pastelColors[index % pastelColors.size]
        }
        canvas.drawRoundRect(rf, radius, radius, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, min(rf.width(), rf.height()) * 0.04f)
            color = Color.argb(80, 255, 255, 255)
        }
        canvas.drawRoundRect(rf, radius, radius, borderPaint)

        val emoji = when (category) {
            MaskCategory.AVATAR -> avatarStickers[index % avatarStickers.size]
            MaskCategory.PHONE -> "🔒"
            MaskCategory.WECHAT -> "🤭"
            MaskCategory.ADDRESS -> "🏠"
            MaskCategory.ORDER_ID -> "🛡️"
            MaskCategory.MANUAL -> "✨"
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = min(rf.width(), rf.height()) * 0.68f
        }
        val baseline = rf.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f

        if (rf.width() > rf.height() * 2.2f) {
            val step = rf.height() * 0.95f
            val count = max(2, (rf.width() / step).toInt())
            val spacing = rf.width() / count
            for (i in 0 until count) {
                val cx = rf.left + spacing * (i + 0.5f)
                val decor = if (i % 2 == 0) emoji else "🌸"
                canvas.drawText(decor, cx, baseline, textPaint)
            }
        } else {
            canvas.drawText(emoji, rf.centerX(), baseline, textPaint)
        }
    }

    fun saveToGallery(context: Context, bitmap: Bitmap): Boolean {
        val fileName = "PrivacyMask_${System.currentTimeMillis()}.png"
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/PrivacyMask"
                    )
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "PrivacyMask"
                )
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            true
        }.getOrDefault(false)
    }
}
