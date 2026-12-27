package com.privacy.automask

import android.graphics.Bitmap
import android.graphics.Rect
import java.util.UUID

// 16 只可爱动物头像（全 App 统一使用这一份列表）
val ANIMAL_STICKERS = listOf(
    "🐱", "🐶", "🐰", "🐼",
    "🐻", "🦊", "🐨", "🐯",
    "🐷", "🐹", "🐸", "🐥",
    "🦁", "🦄", "🐧", "🐮"
)

enum class MaskCategory(val label: String) {
    PHONE("手机号"),
    WECHAT("微信号"),
    ADDRESS("地址/收件"),
    ORDER_ID("订单/证件"),
    AVATAR("头像/人脸"),
    MANUAL("手动贴纸")
}

enum class MaskStyle(val label: String) {
    MOSAIC("像素马赛克"),
    BLUR("柔和模糊"),
    STICKER("可爱贴纸")
}

data class MaskRegion(
    val id: String = UUID.randomUUID().toString(),
    val rect: Rect,
    val category: MaskCategory,
    val matchedText: String = "",
    val enabled: Boolean = true,
    val stickerSeed: Int = ANIMAL_STICKERS.indices.random(),
    val stickerScale: Float = 1.0f,
    val customStickerBitmap: Bitmap? = null
)
