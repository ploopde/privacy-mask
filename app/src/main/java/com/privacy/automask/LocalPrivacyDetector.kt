package com.privacy.automask

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object LocalPrivacyDetector {

    private val textRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val faceDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.03f)
                .build()
        )
    }

    // 手机号（允许OCR产生空格/横线，如 138 1234 5678）
    private val phoneRegex = Regex(
        """(?<!\d)(?:\+?86[\s-]?)?1[3-9]\d[\s-]?\d{4}[\s-]?\d{4}(?!\d)|(?<!\d)0\d{2,3}[\s-]?\d{7,8}(?!\d)"""
    )

    // 微信号（带标签或常见前缀）
    private val wechatLabelRegex = Regex(
        """(?:微信号|微信|Vx|vx|VX|Wx|wx|WX|WeChat|wechat|V信|v信)\s*[:：]?\s*([A-Za-z][A-Za-z0-9_-]{5,19})"""
    )

    // 身份证号
    private val idCardRegex = Regex(
        """(?<!\d)[1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)"""
    )

    // 邮箱
    private val emailRegex = Regex(
        """[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""
    )

    // 订单号/运单号/交易单号
    private val orderLabelRegex = Regex(
        """(?:订单编号|订单号|交易单号|快递单号|运单号|商户单号|物流单号|包裹单号)\s*[:：]?\s*([A-Za-z0-9-]{8,})"""
    )
    private val longNumberRegex = Regex("""(?<!\d)\d{15,24}(?!\d)""")

    // 收货地址/收件人关键词
    private val addressKeywordRegex = Regex(
        """(收货地址|收件地址|寄件地址|配送至|送至|收货人|收件人|详细地址|地址\s*[:：])"""
    )
    private val addressPatternRegex = Regex(
        """([\u4e00-\u9fa5]{2,6}(?:省|自治区|市)|北京|上海|天津|重庆).{0,18}(?:市|区|县|旗|镇|乡|街|路|道|巷|弄|号|室|栋|幢|单元|楼|小区|花园|广场|大厦)"""
    )
    // 门牌号续行（很多订单截图地址会折行到第二行）
    private val addressContinuationRegex = Regex(
        """(?:单元|栋|幢|号楼|室|弄|\d+号|\d+楼|小区|花园|广场|大厦|工业园|公寓)"""
    )

    suspend fun detectAll(bitmap: Bitmap): List<MaskRegion> = withContext(Dispatchers.Default) {
        val image = InputImage.fromBitmap(bitmap, 0)
        val regions = mutableListOf<MaskRegion>()

        // 1. OCR 文字识别与敏感规则匹配
        val ocrText = runCatching { textRecognizer.process(image).awaitTask() }.getOrNull()
        if (ocrText != null) {
            regions += detectSensitiveText(ocrText, bitmap.width, bitmap.height)
        }

        // 2. 人脸检测（覆盖真人头像/自拍）
        val faces = runCatching { faceDetector.process(image).awaitTask() }.getOrNull()
        faces?.forEach { face ->
            val r = expandRect(face.boundingBox, 0.28f, bitmap.width, bitmap.height)
            regions += MaskRegion(rect = r, category = MaskCategory.AVATAR, matchedText = "人脸")
        }

        // 3. 聊天截图左右两列头像启发式检测（覆盖卡通/猫狗/风景头像）
        regions += detectChatAvatars(bitmap, regions)

        // 4. 合并高度重叠的框，避免重复叠加
        deduplicateRegions(regions)
    }

    private fun detectSensitiveText(ocrText: Text, imgW: Int, imgH: Int): List<MaskRegion> {
        val results = mutableListOf<MaskRegion>()
        val allLines = ocrText.textBlocks
            .flatMap { it.lines }
            .sortedBy { it.boundingBox?.top ?: 0 }

        var lastLineWasAddress = false
        var lastAddressBottom = -1

        for (line in allLines) {
            val lineBox = line.boundingBox ?: continue
            val raw = line.text.trim()
            if (raw.isEmpty()) continue

            val compact = raw.replace(" ", "")

            // 手机号
            phoneRegex.findAll(raw).forEach { match ->
                val subRect = estimateSubRect(line, match.range, imgW, imgH)
                results += MaskRegion(rect = subRect, category = MaskCategory.PHONE, matchedText = match.value)
            }

            // 微信号
            wechatLabelRegex.findAll(raw).forEach { match ->
                val targetGroup = match.groups[1] ?: match.groups[0]!!
                val subRect = estimateSubRect(line, targetGroup.range, imgW, imgH)
                results += MaskRegion(rect = subRect, category = MaskCategory.WECHAT, matchedText = targetGroup.value)
            }

            // 身份证 / 邮箱 / 订单号
            idCardRegex.findAll(compact).forEach {
                results += MaskRegion(
                    rect = expandRect(lineBox, 0.08f, imgW, imgH),
                    category = MaskCategory.ORDER_ID,
                    matchedText = "身份证"
                )
            }
            emailRegex.findAll(raw).forEach { match ->
                val subRect = estimateSubRect(line, match.range, imgW, imgH)
                results += MaskRegion(rect = subRect, category = MaskCategory.WECHAT, matchedText = match.value)
            }
            orderLabelRegex.findAll(raw).forEach { match ->
                val targetGroup = match.groups[1] ?: match.groups[0]!!
                val subRect = estimateSubRect(line, targetGroup.range, imgW, imgH)
                results += MaskRegion(rect = subRect, category = MaskCategory.ORDER_ID, matchedText = targetGroup.value)
            }
            if (longNumberRegex.containsMatchIn(compact) && !phoneRegex.containsMatchIn(raw)) {
                results += MaskRegion(
                    rect = expandRect(lineBox, 0.08f, imgW, imgH),
                    category = MaskCategory.ORDER_ID,
                    matchedText = "长编号"
                )
            }

            // 地址识别（含多行续行判断）
            val isAddressLine = addressKeywordRegex.containsMatchIn(raw) || addressPatternRegex.containsMatchIn(compact)
            val isContinuation = lastLineWasAddress &&
                (lineBox.top - lastAddressBottom) in 0..(lineBox.height() * 2) &&
                addressContinuationRegex.containsMatchIn(compact)

            if (isAddressLine || isContinuation) {
                val rect = if (raw.contains(":") || raw.contains("：")) {
                    val colonIdx = max(raw.indexOf(':'), raw.indexOf('：'))
                    if (colonIdx in 1..(raw.length - 3)) {
                        estimateSubRect(line, (colonIdx + 1) until raw.length, imgW, imgH)
                    } else {
                        expandRect(lineBox, 0.08f, imgW, imgH)
                    }
                } else {
                    expandRect(lineBox, 0.08f, imgW, imgH)
                }
                results += MaskRegion(rect = rect, category = MaskCategory.ADDRESS, matchedText = raw.take(12))
                lastLineWasAddress = true
                lastAddressBottom = lineBox.bottom
            } else if (lineBox.top - lastAddressBottom > lineBox.height() * 2) {
                lastLineWasAddress = false
            }
        }
        return results
    }

    private fun estimateSubRect(line: Text.Line, range: IntRange, imgW: Int, imgH: Int): Rect {
        val box = line.boundingBox ?: return Rect()
        val len = line.text.length.coerceAtLeast(1)
        val startFrac = (range.first.toFloat() / len).coerceIn(0f, 1f)
        val endFrac = ((range.last + 1).toFloat() / len).coerceIn(0f, 1f)

        val padY = (box.height() * 0.14f).toInt().coerceAtLeast(4)
        val padX = (box.height() * 0.18f).toInt().coerceAtLeast(6)

        val left = (box.left + box.width() * startFrac).toInt() - padX
        val right = (box.left + box.width() * endFrac).toInt() + padX
        val top = box.top - padY
        val bottom = box.bottom + padY

        return Rect(
            left.coerceIn(0, imgW),
            top.coerceIn(0, imgH),
            right.coerceIn(0, imgW),
            bottom.coerceIn(0, imgH)
        )
    }

    private fun detectChatAvatars(bitmap: Bitmap, existing: List<MaskRegion>): List<MaskRegion> {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 300 || h < 400) return emptyList()

        val sampleW = 180
        val scale = sampleW.toFloat() / w
        val sampleH = (h * scale).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, false)

        val bgSamples = mutableListOf<Int>()
        for (y in (sampleH * 0.15).toInt() until (sampleH * 0.85).toInt() step 8) {
            bgSamples += small.getPixel((sampleW * 0.015).toInt().coerceIn(0, sampleW - 1), y)
            bgSamples += small.getPixel((sampleW * 0.985).toInt().coerceIn(0, sampleW - 1), y)
        }
        if (bgSamples.isEmpty()) {
            small.recycle()
            return emptyList()
        }
        val bgR = bgSamples.map { Color.red(it) }.sorted()[bgSamples.size / 2]
        val bgG = bgSamples.map { Color.green(it) }.sorted()[bgSamples.size / 2]
        val bgB = bgSamples.map { Color.blue(it) }.sorted()[bgSamples.size / 2]

        fun isBg(px: Int): Boolean {
            val dr = abs(Color.red(px) - bgR)
            val dg = abs(Color.green(px) - bgG)
            val db = abs(Color.blue(px) - bgB)
            return dr + dg + db < 42
        }

        val found = mutableListOf<MaskRegion>()
        val leftRange = (sampleW * 0.02).toInt()..(sampleW * 0.15).toInt()
        val rightRange = (sampleW * 0.85).toInt()..(sampleW * 0.98).toInt()

        for (xRange in listOf(leftRange, rightRange)) {
            val bandW = xRange.last - xRange.first + 1
            var y = (sampleH * 0.09).toInt()
            val maxY = (sampleH * 0.91).toInt()

            while (y < maxY) {
                val nonBgRatio = countNonBgRatio(small, xRange, y, ::isBg)
                if (nonBgRatio > 0.45f) {
                    val startY = y
                    while (y < maxY && countNonBgRatio(small, xRange, y, ::isBg) > 0.35f) {
                        y++
                    }
                    val blockH = y - startY
                    if (blockH in (bandW * 0.60f).toInt()..(bandW * 1.40f).toInt()) {
                        if (hasVisualComplexity(small, xRange, startY, y)) {
                            val pad = (blockH * 0.08f).toInt()
                            val rect = Rect(
                                ((xRange.first - pad) / scale).toInt().coerceIn(0, w),
                                ((startY - pad) / scale).toInt().coerceIn(0, h),
                                ((xRange.last + pad) / scale).toInt().coerceIn(0, w),
                                ((y + pad) / scale).toInt().coerceIn(0, h)
                            )
                            val alreadyCovered = existing.any { iou(it.rect, rect) > 0.35f }
                            if (!alreadyCovered) {
                                found += MaskRegion(
                                    rect = rect,
                                    category = MaskCategory.AVATAR,
                                    matchedText = "聊天头像"
                                )
                            }
                        }
                    }
                }
                y++
            }
        }

        small.recycle()
        return found
    }

    private fun countNonBgRatio(
        bmp: Bitmap,
        xRange: IntRange,
        y: Int,
        isBg: (Int) -> Boolean
    ): Float {
        var nonBg = 0
        var total = 0
        for (x in xRange) {
            total++
            if (!isBg(bmp.getPixel(x, y))) nonBg++
        }
        return if (total == 0) 0f else nonBg.toFloat() / total
    }

    private fun hasVisualComplexity(bmp: Bitmap, xRange: IntRange, startY: Int, endY: Int): Boolean {
        var sumR = 0L; var sumG = 0L; var sumB = 0L; var count = 0
        val pixels = mutableListOf<Int>()
        for (y in startY until endY step 2) {
            for (x in xRange step 2) {
                val p = bmp.getPixel(x, y)
                pixels += p
                sumR += Color.red(p)
                sumG += Color.green(p)
                sumB += Color.blue(p)
                count++
            }
        }
        if (count == 0) return false
        val avgR = sumR / count
        val avgG = sumG / count
        val avgB = sumB / count
        val variance = pixels.sumOf { p ->
            val dr = Color.red(p) - avgR
            val dg = Color.green(p) - avgG
            val db = Color.blue(p) - avgB
            (dr * dr + dg * dg + db * db).toDouble()
        } / count
        return variance > 450.0
    }

    private fun expandRect(rect: Rect, ratio: Float, imgW: Int, imgH: Int): Rect {
        val dx = (rect.width() * ratio).toInt().coerceAtLeast(4)
        val dy = (rect.height() * ratio).toInt().coerceAtLeast(4)
        return Rect(
            (rect.left - dx).coerceIn(0, imgW),
            (rect.top - dy).coerceIn(0, imgH),
            (rect.right + dx).coerceIn(0, imgW),
            (rect.bottom + dy).coerceIn(0, imgH)
        )
    }

    private fun deduplicateRegions(input: List<MaskRegion>): List<MaskRegion> {
        val sorted = input.sortedByDescending { it.rect.width() * it.rect.height() }
        val result = mutableListOf<MaskRegion>()
        for (candidate in sorted) {
            val dup = result.any { existing ->
                iou(existing.rect, candidate.rect) > 0.55f
            }
            if (!dup) result += candidate
        }
        return result
    }

    private fun iou(a: Rect, b: Rect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left).toLong() * (bottom - top).toLong()
        val areaA = a.width().toLong() * a.height().toLong()
        val areaB = b.width().toLong() * b.height().toLong()
        val union = areaA + areaB - inter
        return if (union <= 0L) 0f else inter.toFloat() / union.toFloat()
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
    }
}
