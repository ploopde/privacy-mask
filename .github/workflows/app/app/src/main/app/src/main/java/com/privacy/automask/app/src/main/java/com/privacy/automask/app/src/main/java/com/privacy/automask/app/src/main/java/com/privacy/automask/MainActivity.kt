package com.privacy.automask

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFFFF5C8A),
                    secondary = Color(0xFF6C63FF),
                    background = Color(0xFFFAF8FB),
                    surface = Color.White
                )
            ) {
                PrivacyMaskApp()
            }
        }
    }
}

@Composable
private fun PrivacyMaskApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var regions by remember { mutableStateOf<List<MaskRegion>>(emptyList()) }
    var currentStyle by remember { mutableStateOf(MaskStyle.STICKER) }
    var isDetecting by remember { mutableStateOf(false) }
    var showGuideBoxes by remember { mutableStateOf(true) }
    var showOriginal by remember { mutableStateOf(false) }

    val previewBitmap by remember(sourceBitmap, regions, currentStyle) {
        derivedStateOf {
            sourceBitmap?.let { ImageMaskRenderer.render(it, regions, currentStyle) }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isDetecting = true
            val bmp = withContext(Dispatchers.IO) { loadBitmap(context, uri) }
            if (bmp == null) {
                Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
                isDetecting = false
                return@launch
            }
            sourceBitmap = bmp
            regions = emptyList()
            showOriginal = false
            val detected = LocalPrivacyDetector.detectAll(bmp)
            regions = detected
            isDetecting = false
            val msg = if (detected.isEmpty()) "未发现隐私项，可手动拖拽补码" else "已自动识别 ${detected.size} 处隐私"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // 顶部栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "一键打码隐私器",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF222222)
                    )
                    Text(
                        "🔒 纯本地离线 · 零联网权限",
                        fontSize = 12.sp,
                        color = Color(0xFF2E9E5B),
                        fontWeight = FontWeight.Medium
                    )
                }

                if (sourceBitmap != null) {
                    TextButton(onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("换图")
                    }
                }
            }

            // 中间预览编辑区
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .background(Color(0xFFEDEAF0), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = sourceBitmap
                if (bmp == null) {
                    EmptyStateCard {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                } else {
                    InteractiveMaskCanvas(
                        displayBitmap = if (showOriginal) bmp else (previewBitmap ?: bmp),
                        imgWidth = bmp.width,
                        imgHeight = bmp.height,
                        regions = regions,
                        showGuideBoxes = showGuideBoxes,
                        onToggleRegion = { id ->
                            regions = regions.map {
                                if (it.id == id) it.copy(enabled = !it.enabled) else it
                            }
                        },
                        onAddManualRegion = { rect ->
                            regions = regions + MaskRegion(
                                rect = rect,
                                category = MaskCategory.MANUAL,
                                matchedText = "手动"
                            )
                        }
                    )
                }

                if (isDetecting) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(shape = RoundedCornerShape(16.dp)) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("正在本地识别隐私信息…")
                            }
                        }
                    }
                }
            }

            // 底部控制面板
            if (sourceBitmap != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 样式切换
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MaskStyle.entries.forEach { style ->
                            val selected = currentStyle == style
                            FilterChip(
                                selected = selected,
                                onClick = { currentStyle = style },
                                label = { Text(style.label, fontSize = 13.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // 类别快速开关
                    val detectedCategories = regions.map { it.category }.distinct()
                    if (detectedCategories.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            detectedCategories.forEach { cat ->
                                val items = regions.filter { it.category == cat }
                                val allEnabled = items.any { it.enabled }
                                AssistChip(
                                    onClick = {
                                        val next = !allEnabled
                                        regions = regions.map {
                                            if (it.category == cat) it.copy(enabled = next) else it
                                        }
                                    },
                                    label = {
                                        Text("${cat.label}(${items.size})", fontSize = 12.sp)
                                    },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = if (allEnabled) Color(0xFFFFE4EC) else Color.White
                                    )
                                )
                            }
                        }
                    }

                    // 提示与工具按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "点击框可开关 · 拖拽可手动补码",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                        Row {
                            TextButton(onClick = { showGuideBoxes = !showGuideBoxes }) {
                                Text(if (showGuideBoxes) "隐藏虚框" else "显示虚框", fontSize = 12.sp)
                            }
                            TextButton(onClick = { showOriginal = !showOriginal }) {
                                Text(if (showOriginal) "看效果" else "看原图", fontSize = 12.sp)
                            }
                        }
                    }

                    // 操作按钮行
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                regions = regions.dropLast(1)
                            },
                            enabled = regions.isNotEmpty(),
                            modifier = Modifier.weight(0.35f)
                        ) {
                            Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("撤销")
                        }

                        Button(
                            onClick = {
                                val out = previewBitmap ?: return@Button
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        ImageMaskRenderer.saveToGallery(context, out)
                                    }
                                    Toast.makeText(
                                        context,
                                        if (ok) "已保存到相册 Pictures/PrivacyMask" else "保存失败，请检查权限",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            modifier = Modifier.weight(0.65f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("一键保存高清图", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(onPick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(28.dp)
    ) {
        Icon(
            Icons.Rounded.Security,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "晒图前，一键自动打码",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "自动识别聊天/订单截图里的\n微信号 · 手机号 · 地址 · 订单号 · 头像",
            fontSize = 13.sp,
            color = Color.Gray
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onPick,
            shape = RoundedCornerShape(24.dp),
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp)
        ) {
            Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("选择截图开始自动打码", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun InteractiveMaskCanvas(
    displayBitmap: Bitmap,
    imgWidth: Int,
    imgHeight: Int,
    regions: List<MaskRegion>,
    showGuideBoxes: Boolean,
    onToggleRegion: (String) -> Unit,
    onAddManualRegion: (Rect) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val scale = min(boxW / imgWidth, boxH / imgHeight)
        val drawW = imgWidth * scale
        val drawH = imgHeight * scale
        val offsetX = (boxW - drawW) / 2f
        val offsetY = (boxH - drawH) / 2f

        var dragStart by remember { mutableStateOf<Offset?>(null) }
        var dragEnd by remember { mutableStateOf<Offset?>(null) }

        fun viewToBitmap(p: Offset): Pair<Int, Int> {
            val bx = ((p.x - offsetX) / scale).toInt().coerceIn(0, imgWidth)
            val by = ((p.y - offsetY) / scale).toInt().coerceIn(0, imgHeight)
            return bx to by
        }

        Image(
            bitmap = displayBitmap.asImageBitmap(),
            contentDescription = "preview",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(regions, scale, offsetX, offsetY) {
                    detectTapGestures { tap ->
                        val (bx, by) = viewToBitmap(tap)
                        val hit = regions.lastOrNull { it.rect.contains(bx, by) }
                        if (hit != null) onToggleRegion(hit.id)
                    }
                }
                .pointerInput(scale, offsetX, offsetY) {
                    detectDragGestures(
                        onDragStart = { start ->
                            dragStart = start
                            dragEnd = start
                        },
                        onDrag = { change, _ ->
                            dragEnd = change.position
                        },
                        onDragEnd = {
                            val s = dragStart
                            val e = dragEnd
                            if (s != null && e != null) {
                                val (x1, y1) = viewToBitmap(s)
                                val (x2, y2) = viewToBitmap(e)
                                val r = Rect(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))
                                if (r.width() > 24 && r.height() > 16) {
                                    onAddManualRegion(r)
                                }
                            }
                            dragStart = null
                            dragEnd = null
                        },
                        onDragCancel = {
                            dragStart = null
                            dragEnd = null
                        }
                    )
                }
        ) {
            if (showGuideBoxes) {
                regions.forEach { region ->
                    val left = offsetX + region.rect.left * scale
                    val top = offsetY + region.rect.top * scale
                    val w = region.rect.width() * scale
                    val h = region.rect.height() * scale
                    drawRect(
                        color = if (region.enabled) Color(0xFFFF5C8A).copy(alpha = 0.75f)
                        else Color.Gray.copy(alpha = 0.5f),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        style = Stroke(width = if (region.enabled) 2.5f else 2f)
                    )
                }
            }

            val s = dragStart
            val e = dragEnd
            if (s != null && e != null) {
                drawRect(
                    color = Color(0xFF6C63FF).copy(alpha = 0.25f),
                    topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                    size = Size(kotlin.math.abs(e.x - s.x), kotlin.math.abs(e.y - s.y))
                )
                drawRect(
                    color = Color(0xFF6C63FF),
                    topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                    size = Size(kotlin.math.abs(e.x - s.x), kotlin.math.abs(e.y - s.y)),
                    style = Stroke(width = 3f)
                )
            }
        }
    }
}

private fun loadBitmap(context: android.content.Context, uri: Uri): Bitmap? {
    return runCatching {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            }
        } ?: return null

        val maxSide = 2800
        if (max(raw.width, raw.height) <= maxSide) return raw
        val ratio = maxSide.toFloat() / max(raw.width, raw.height)
        Bitmap.createScaledBitmap(raw, (raw.width * ratio).toInt(), (raw.height * ratio).toInt(), true)
    }.getOrNull()
}
