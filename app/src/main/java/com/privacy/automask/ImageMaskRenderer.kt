package com.privacy.automask

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
                MaskStyle.STICKER -> drawSticker(canvas, r, region)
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

    private fun drawSticker(canvas: Canvas, r: Rect, region: MaskRegion) {
        val customBmp = region.customStickerBitmap
        if (customBmp != null && !customBmp.isRecycled) {
            drawCustomImageSticker(canvas, r, customBmp, region.stickerScale)
        } else {
            drawCuteAnimalSticker(canvas, r, region.stickerSeed, region.stickerScale)
        }
    }

    /**
     * 绘制用户从相册挑选的自定义贴纸：
     * 方形/头像区域自动裁成正圆贴合头像；长条区域自动裁成圆角长条不拉伸变形。
     */
    private fun drawCustomImageSticker(
        canvas: Canvas,
        r: Rect,
        stickerBmp: Bitmap,
        userScale: Float
    ) {
        val rf = RectF(r)
        val scale = userScale.coerceIn(0.6f, 1.8f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val isNearSquare = rf.width() <= rf.height() * 1.45f && rf.height() <= rf.width() * 1.45f
        val drawRect = if (isNearSquare) {
            val side = min(rf.width(), rf.height()) * 1.04f * scale
            RectF(
                rf.centerX() - side / 2f,
                rf.centerY() - side / 2f,
                rf.centerX() + side / 2f,
                rf.centerY() + side / 2f
            )
        } else {
            val hw = rf.width() * 0.5f * scale
            val hh = rf.height() * 0.5f * scale
            RectF(
                rf.centerX() - hw,
                rf.centerY() - hh,
                rf.centerX() + hw,
                rf.centerY() + hh
            )
        }

        val srcRect = centerCropRect(
            stickerBmp.width,
            stickerBmp.height,
            drawRect.width(),
            drawRect.height()
        )

        canvas.save()
        val path = Path()
        if (isNearSquare) {
            path.addOval(drawRect, Path.Direction.CW)
        } else {
            val radius = min(drawRect.width(), drawRect.height()) * 0.35f
            path.addRoundRect(drawRect, radius, radius, Path.Direction.CW)
        }
        canvas.clipPath(path)
        canvas.drawBitmap(stickerBmp, srcRect, drawRect, paint)
        canvas.restore()
    }

    private fun centerCropRect(srcW: Int, srcH: Int, dstW: Float, dstH: Float): Rect {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0f || dstH <= 0f) {
            return Rect(0, 0, max(1, srcW), max(1, srcH))
        }
        val srcRatio = srcW.toFloat() / srcH
        val dstRatio = dstW / dstH
        return if (srcRatio > dstRatio) {
            val cropW = (srcH * dstRatio).toInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstRatio).toInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }
    }

    /**
     * 纯可爱动物贴纸：完全无背景底块、无外框！
     * 使用 getTextBounds() 精确测量动物表情真实可见轮廓，去掉手机字体透明留白，
     * 严格按每个头像自己的真实尺寸自适应缩放并居中。
     */
    private fun drawCuteAnimalSticker(
        canvas: Canvas,
        r: Rect,
        seed: Int,
        userScale: Float
    ) {
        val rf = RectF(r)
        val scale = userScale.coerceIn(0.6f, 1.8f)
        val countTotal = ANIMAL_STICKERS.size
        val baseIdx = ((seed % countTotal) + countTotal) % countTotal

        when {
            // 横向长条（如手机号、地址、手动拉长条）
            rf.width() > rf.height() * 1.45f -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = rf.height() * 1.05f * scale
                }
                val baseline = rf.centerY() - (paint.descent() + paint.ascent()) / 2f
                val step = rf.height() * 0.72f * scale
                val count = max(2, ((rf.width() - rf.height() * 0.35f) / max(10f, step)).toInt() + 1)
                val startX = rf.left + rf.height() * 0.42f
                val endX = rf.right - rf.height() * 0.42f
                val spacing = if (count > 1) (endX - startX) / (count - 1) else 0f

                for (i in 0 until count) {
                    val cx = if (count == 1) rf.centerX() else startX + spacing * i
                    val animal = ANIMAL_STICKERS[(baseIdx + i) % countTotal]
                    canvas.drawText(animal, cx, baseline, paint)
                }
            }
            // 纵向长条
            rf.height() > rf.width() * 1.45f -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = rf.width() * 1.05f * scale
                }
                val step = rf.width() * 0.72f * scale
                val count = max(2, ((rf.height() - rf.width() * 0.35f) / max(10f, step)).toInt() + 1)
                val startY = rf.top + rf.width() * 0.45f
                val endY = rf.bottom - rf.width() * 0.45f
                val spacing = if (count > 1) (endY - startY) / (count - 1) else 0f

                for (i in 0 until count) {
                    val cy = if (count == 1) rf.centerY() else startY + spacing * i
                    val baseline = cy - (paint.descent() + paint.ascent()) / 2f
                    val animal = ANIMAL_STICKERS[(baseIdx + i) % countTotal]
                    canvas.drawText(animal, rf.centerX(), baseline, paint)
                }
            }
            // 单个头像区域：精准按真实可见轮廓贴合头像大小并绝对居中
            else -> {
                val animal = ANIMAL_STICKERS[baseIdx]
                drawFittedSingleEmoji(canvas, rf, animal, scale)
            }
        }
    }

    private fun drawFittedSingleEmoji(
        canvas: Canvas,
        rf: RectF,
        emoji: String,
        userScale: Float
    ) {
        val probeSize = 100f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            textSize = probeSize
        }
        val bounds = Rect()
        paint.getTextBounds(emoji, 0, emoji.length, bounds)

        val bw = bounds.width().toFloat()
        val bh = bounds.height().toFloat()

        if (bw > 10f && bh > 10f) {
            val targetW = rf.width() * 1.08f * userScale
            val targetH = rf.height() * 1.08f * userScale
            val fitScale = min(targetW / bw, targetH / bh)
            paint.textSize = (probeSize * fitScale).coerceIn(12f, max(rf.width(), rf.height()) * 2.5f)
            paint.getTextBounds(emoji, 0, emoji.length, bounds)

            val drawX = rf.centerX() - bounds.exactCenterX()
            val drawY = rf.centerY() - bounds.exactCenterY()
            canvas.drawText(emoji, drawX, drawY, paint)
        } else {
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = min(rf.width(), rf.height()) * 1.1f * userScale
            val baseline = rf.centerY() - (paint.descent() + paint.ascent()) / 2f
            canvas.drawText(emoji, rf.centerX(), baseline, paint)
        }
    }

    fun saveToGallery(context: Context, bitmap: Bitmap): Boolean {
        val fileName = "PrivacyMask_v1.2.0_${System.currentTimeMillis()}.png"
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
