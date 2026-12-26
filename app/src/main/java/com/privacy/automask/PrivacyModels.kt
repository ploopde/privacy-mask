package com.privacy.automask

import android.graphics.Rect
import java.util.UUID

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
    val stickerSeed: Int = (0..999).random()
)
