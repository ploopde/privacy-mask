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

    // 只保留可爱动物头像，无任何多余符号和外框
    private val animalStickers = listOf(
        "🐱", "🐶", "🐰", "🐼", "🐻", "🦊", "🐨",
        "🐯", "🐷", "🐹", "🐸", "🐥", "🦁"
    )

    fun render(
        source: Bitmap,
        regions: List<MaskRegion>,
        style: MaskStyle
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)

        regions.filter { it.enabled }.forEach { region ->
            val r = Rect(
                region.rect.left.coerceIn(0, out.width),
                region.rect.top.coerceIn(0, out.height),
                region.rect.right.coerceIn(0, out.width),
                region.rect.bottom.coerceIn(0, out.height)
            )
            if (r.width() <= 2 || r.height() <= 2) return@forEach

            when (style) {
                MaskStyle.MOSAIC -> drawMosaic(source, canvas, r)
                MaskStyle.BLUR -> drawSoftBlur(source, canvas, r)
                MaskStyle.STICKER -> drawCuteAnimalSticker(canvas, r, region.stickerSeed)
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

    /**
     * 纯可爱动物贴纸：完全无背景底块、无外框！
     * 方形/圆形区域画 1 个大动物头像；长条区域用紧密排列的小动物脸盖严实。
     */
    private fun drawCuteAnimalSticker(
        canvas: Canvas,
        r: Rect,
        seed: Int
    ) {
        val rf = RectF(r)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }

        when {
            rf.width() > rf.height() * 1.45f -> {
                val iconSize = rf.height() * 1.02f
                paint.textSize = iconSize
                val baseline = rf.centerY() - (paint.descent() + paint.ascent()) / 2f
                val step = iconSize * 0.72f
                val count = max(2, ((rf.width() - iconSize * 0.35f) / step).toInt() + 1)
                val startX = rf.left + iconSize * 0.42f
                val endX = rf.right - iconSize * 0.42f
                val spacing = if (count > 1) (endX - startX) / (count - 1) else 0f

                for (i in 0 until count) {
                    val cx = if (count == 1) rf.centerX() else startX + spacing * i
                    val animal = animalStickers[(seed + i) % animalStickers.size]
                    canvas.drawText(animal, cx, baseline, paint)
                }
            }
            rf.height() > rf.width() * 1.45f -> {
                val iconSize = rf.width() * 1.02f
                paint.textSize = iconSize
                val step = iconSize * 0.72f
                val count = max(2, ((rf.height() - iconSize * 0.35f) / step).toInt() + 1)
                val startY = rf.top + iconSize * 0.45f
                val endY = rf.bottom - iconSize * 0.45f
                val spacing = if (count > 1) (endY - startY) / (count - 1) else 0f

                for (i in 0 until count) {
                    val cy = if (count == 1) rf.centerY() else startY + spacing * i
                    val baseline = cy - (paint.descent() + paint.ascent()) / 2f
                    val animal = animalStickers[(seed + i) % animalStickers.size]
                    canvas.drawText(animal, rf.centerX(), baseline, paint)
                }
            }
            else -> {
                paint.textSize = min(rf.width(), rf.height()) * 1.06f
                val baseline = rf.centerY() - (paint.descent() + paint.ascent()) / 2f
                val animal = animalStickers[seed % animalStickers.size]
                canvas.drawText(animal, rf.centerX(), baseline, paint)
            }
        }
    }

    fun saveToGallery(context: Context, bitmap: Bitmap): Boolean {
        val fileName = "PrivacyMask_v1.1.0_${System.currentTimeMillis()}.png"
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
