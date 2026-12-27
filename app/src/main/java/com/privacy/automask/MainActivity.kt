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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val APP_VERSION = "v1.2.0"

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

private enum class DragMode {
    NONE, CREATE, MOVE,
    HANDLE_TL, HANDLE_T, HANDLE_TR, HANDLE_R,
    HANDLE_BR, HANDLE_B, HANDLE_BL, HANDLE_L
}

@Composable
private fun PrivacyMaskApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var regions by remember { mutableStateOf<List<MaskRegion>>(emptyList()) }
    var currentStyle by remember { mutableStateOf(MaskStyle.STICKER) }
    var isDetecting by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var addMode by remember { mutableStateOf(false) }
    var showStickerPicker by remember { mutableStateOf(false) }

    val selectedRegion = regions.firstOrNull { it.id == selectedId && it.enabled }

    val previewBitmap by remember(sourceBitmap, regions, currentStyle) {
        derivedStateOf {
            sourceBitmap?.let { ImageMaskRenderer.render(it, regions, currentStyle) }
        }
    }

    // 选待打码主图
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isDetecting = true
            val bmp = withContext(Dispatchers.IO) { loadBitmap(context, uri, maxSide = 2800) }
            if (bmp == null) {
                Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
                isDetecting = false
                return@launch
            }
            sourceBitmap = bmp
            regions = emptyList()
            selectedId = null
            addMode = false
            showOriginal = false
            showStickerPicker = false
            val detected = LocalPrivacyDetector.detectAll(bmp)
            regions = detected
            isDetecting = false
            val msg = if (detected.isEmpty()) {
                "未发现隐私项，点「+ 手动添加贴纸」盖住"
            } else {
                "已识别 ${detected.size} 处，点贴纸可换头像/微调大小/删除"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // 从相册选一张图当自定义遮挡贴纸
    val customStickerPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val targetId = selectedId ?: return@rememberLauncherForActivityResult
        scope.launch {
            val stickerBmp = withContext(Dispatchers.IO) { loadBitmap(context, uri, maxSide = 512) }
            if (stickerBmp == null) {
                Toast.makeText(context, "贴纸图片读取失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            regions = regions.map {
                if (it.id == targetId) it.copy(customStickerBitmap = stickerBmp) else it
            }
            showStickerPicker = false
            Toast.makeText(context, "已换成你的专属图片贴纸！", Toast.LENGTH_SHORT).show()
        }
    }

    // 弹出「自选头像 / 动物」选择窗口
    if (showStickerPicker && selectedRegion != null) {
        val currentIdx = ((selectedRegion.stickerSeed % ANIMAL_STICKERS.size) + ANIMAL_STICKERS.size) % ANIMAL_STICKERS.size
        AlertDialog(
            onDismissRequest = { showStickerPicker = false },
            title = {
                Text("选择遮挡头像", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("点一个喜欢的动物立刻换上：", fontSize = 12.sp, color = Color.Gray)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ANIMAL_STICKERS.chunked(4).forEachIndexed { rowIdx, rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                rowItems.forEachIndexed { colIdx, emoji ->
                                    val idx = rowIdx * 4 + colIdx
                                    val isChosen = selectedRegion.customStickerBitmap == null && idx == currentIdx
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(CircleShape)
                                            .background(if (isChosen) Color(0xFFFFE4EC) else Color(0xFFF6F4F8))
                                            .border(
                                                width = if (isChosen) 2.dp else 1.dp,
                                                color = if (isChosen) Color(0xFFFF477E) else Color.Transparent,
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                regions = regions.map {
                                                    if (it.id == selectedRegion.id) {
                                                        it.copy(stickerSeed = idx, customStickerBitmap = null)
                                                    } else it
                                                }
                                            }
                                    ) {
                                        Text(emoji, fontSize = 28.sp)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    // 从相册选自己喜欢的图片当贴纸
                    OutlinedButton(
                        onClick = {
                            customStickerPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("从相册选图当贴纸", fontWeight = FontWeight.Bold)
                    }

                    // 一键把当前头像样式套用到所有头像
                    TextButton(
                        onClick = {
                            val hasAvatar = regions.any { it.category == MaskCategory.AVATAR }
                            val updatedCount = regions.count {
                                if (hasAvatar) it.category == MaskCategory.AVATAR else true
                            }
                            regions = regions.map { r ->
                                val match = if (hasAvatar) r.category == MaskCategory.AVATAR else true
                                if (match) {
                                    r.copy(
                                        stickerSeed = selectedRegion.stickerSeed,
                                        customStickerBitmap = selectedRegion.customStickerBitmap
                                    )
                                } else r
                            }
                            showStickerPicker = false
                            Toast.makeText(context, "已统一应用到 $updatedCount 处头像", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("全部头像都换成它", color = Color(0xFF6C63FF), fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showStickerPicker = false }) {
                    Text("确定")
                }
            }
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // 顶部标题栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "一键打码隐私器",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF222222)
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = Color(0xFFFFE4EC),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                APP_VERSION,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFF477E),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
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

            // 中间图片编辑区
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
                        selectedId = if (showOriginal) null else selectedId,
                        addMode = addMode,
                        onSelectRegion = { id -> selectedId = id },
                        onUpdateRegionRect = { id, newRect ->
                            regions = regions.map {
                                if (it.id == id) it.copy(rect = newRect) else it
                            }
                        },
                        onAddManualRegion = { rect ->
                            val newItem = MaskRegion(
                                rect = rect,
                                category = MaskCategory.MANUAL,
                                matchedText = "手动"
                            )
                            regions = regions + newItem
                            selectedId = newItem.id
                            addMode = false
                            showOriginal = false
                        }
                    )

                    when {
                        addMode -> {
                            Surface(
                                color = Color(0xFFFF477E),
                                shape = RoundedCornerShape(20.dp),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 10.dp)
                            ) {
                                Text(
                                    "👆 在照片上按住拖动，松手就盖上贴纸",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                        selectedRegion != null && !showOriginal -> {
                            Surface(
                                color = Color.Black.copy(alpha = 0.72f),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 10.dp)
                            ) {
                                Text(
                                    "拖圆点拉大/缩小 · 按住贴纸挪位置",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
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

            // 底部操作区
            if (sourceBitmap != null) {
                val bmp = sourceBitmap!!
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 选中贴纸后的专属工具条 + 贴合大小微调滑块
                    if (selectedRegion != null && !showOriginal) {
                        Surface(
                            color = Color(0xFFFFF0F5),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFFFC1D4)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (currentStyle == MaskStyle.STICKER) {
                                        TextButton(onClick = { showStickerPicker = true }) {
                                            Icon(Icons.Rounded.Pets, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(3.dp))
                                            Text("换头像", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    TextButton(onClick = {
                                        regions = regions.map {
                                            if (it.id == selectedRegion.id) {
                                                it.copy(rect = expandRectByRatio(it.rect, 0.16f, bmp.width, bmp.height))
                                            } else it
                                        }
                                    }) {
                                        Icon(Icons.Rounded.ZoomIn, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("放大框", fontSize = 13.sp)
                                    }

                                    TextButton(
                                        onClick = {
                                            regions = regions.filterNot { it.id == selectedRegion.id }
                                            selectedId = null
                                        },
                                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFD93025))
                                    ) {
                                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("删除", fontSize = 13.sp)
                                    }

                                    TextButton(onClick = { selectedId = null }) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("完成", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                // 仅在可爱贴纸模式下显示「贴纸大小微调」滑块
                                if (currentStyle == MaskStyle.STICKER) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("贴纸大小", fontSize = 12.sp, color = Color(0xFF555555))
                                        Spacer(Modifier.width(8.dp))
                                        Slider(
                                            value = selectedRegion.stickerScale,
                                            onValueChange = { newScale ->
                                                regions = regions.map {
                                                    if (it.id == selectedRegion.id) {
                                                        it.copy(stickerScale = newScale)
                                                    } else it
                                                }
                                            },
                                            valueRange = 0.70f..1.45f,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "${(selectedRegion.stickerScale * 100).roundToInt()}%",
                                            fontSize = 12.sp,
                                            color = Color(0xFFFF477E),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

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

                    // 「+ 手动添加贴纸」+「看原图」+「撤销」
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                addMode = !addMode
                                if (addMode) {
                                    selectedId = null
                                    showOriginal = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (addMode) Color(0xFF6C63FF) else Color(0xFFFFE4EC),
                                contentColor = if (addMode) Color.White else Color(0xFFD62B66)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Icon(
                                if (addMode) Icons.Rounded.Close else Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (addMode) "取消框选" else "手动添加贴纸",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = { showOriginal = !showOriginal },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(0.75f)
                        ) {
                            Text(if (showOriginal) "看效果" else "看原图", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val last = regions.lastOrNull()
                                if (last != null) {
                                    if (selectedId == last.id) selectedId = null
                                    regions = regions.dropLast(1)
                                }
                            },
                            enabled = regions.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(0.7f)
                        ) {
                            Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("撤销", fontSize = 12.sp)
                        }
                    }

                    // 类别快捷显隐
                    val detectedCategories = regions.map { it.category }.distinct()
                    if (detectedCategories.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("快捷显隐：", fontSize = 11.sp, color = Color.Gray)
                            detectedCategories.forEach { cat ->
                                val items = regions.filter { it.category == cat }
                                val anyEnabled = items.any { it.enabled }
                                AssistChip(
                                    onClick = {
                                        val next = !anyEnabled
                                        if (!next && selectedRegion?.category == cat) {
                                            selectedId = null
                                        }
                                        regions = regions.map {
                                            if (it.category == cat) it.copy(enabled = next) else it
                                        }
                                    },
                                    label = {
                                        Text(
                                            "${cat.label}(${items.size})",
                                            fontSize = 12.sp,
                                            color = if (anyEnabled) Color(0xFF222222) else Color.Gray
                                        )
                                    },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = if (anyEnabled) Color(0xFFFFE4EC) else Color(0xFFF3F3F3)
                                    )
                                )
                            }
                        }
                    }

                    // 一键保存
                    Button(
                        onClick = {
                            selectedId = null
                            addMode = false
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
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("一键保存高清图", fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
    selectedId: String?,
    addMode: Boolean,
    onSelectRegion: (String?) -> Unit,
    onUpdateRegionRect: (String, Rect) -> Unit,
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

        val curRegions by rememberUpdatedState(regions)
        val curSelectedId by rememberUpdatedState(selectedId)
        val curAddMode by rememberUpdatedState(addMode)
        val curScale by rememberUpdatedState(scale)
        val curOffsetX by rememberUpdatedState(offsetX)
        val curOffsetY by rememberUpdatedState(offsetY)
        val curImgW by rememberUpdatedState(imgWidth)
        val curImgH by rememberUpdatedState(imgHeight)
        val curOnSelect by rememberUpdatedState(onSelectRegion)
        val curOnUpdate by rememberUpdatedState(onUpdateRegionRect)
        val curOnAdd by rememberUpdatedState(onAddManualRegion)

        var dragMode by remember { mutableStateOf(DragMode.NONE) }
        var dragStartView by remember { mutableStateOf<Offset?>(null) }
        var dragCurrentView by remember { mutableStateOf<Offset?>(null) }
        var dragTargetId by remember { mutableStateOf<String?>(null) }
        var dragInitialRect by remember { mutableStateOf<Rect?>(null) }

        fun viewToBmpX(vx: Float): Int = ((vx - curOffsetX) / curScale).toInt().coerceIn(0, curImgW)
        fun viewToBmpY(vy: Float): Int = ((vy - curOffsetY) / curScale).toInt().coerceIn(0, curImgH)

        fun detectHandle(pos: Offset, rect: Rect): DragMode {
            val l = curOffsetX + rect.left * curScale
            val t = curOffsetY + rect.top * curScale
            val r = curOffsetX + rect.right * curScale
            val b = curOffsetY + rect.bottom * curScale
            val cx = (l + r) / 2f
            val cy = (t + b) / 2f
            val hitR = 46f

            fun near(x: Float, y: Float) = hypot(pos.x - x, pos.y - y) <= hitR

            return when {
                near(l, t) -> DragMode.HANDLE_TL
                near(r, t) -> DragMode.HANDLE_TR
                near(r, b) -> DragMode.HANDLE_BR
                near(l, b) -> DragMode.HANDLE_BL
                near(cx, t) -> DragMode.HANDLE_T
                near(r, cy) -> DragMode.HANDLE_R
                near(cx, b) -> DragMode.HANDLE_B
                near(l, cy) -> DragMode.HANDLE_L
                else -> DragMode.NONE
            }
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
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        if (curAddMode) return@detectTapGestures
                        val bx = viewToBmpX(tap.x)
                        val by = viewToBmpY(tap.y)
                        val hit = curRegions.lastOrNull { it.enabled && it.rect.contains(bx, by) }
                        curOnSelect(hit?.id)
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            dragStartView = start
                            dragCurrentView = start

                            if (curAddMode) {
                                dragMode = DragMode.CREATE
                                dragTargetId = null
                                dragInitialRect = null
                                return@detectDragGestures
                            }

                            val sel = curRegions.firstOrNull { it.id == curSelectedId && it.enabled }
                            if (sel != null) {
                                val handle = detectHandle(start, sel.rect)
                                if (handle != DragMode.NONE) {
                                    dragMode = handle
                                    dragTargetId = sel.id
                                    dragInitialRect = Rect(sel.rect)
                                    return@detectDragGestures
                                }
                            }

                            val bx = viewToBmpX(start.x)
                            val by = viewToBmpY(start.y)
                            val hit = curRegions.lastOrNull { it.enabled && it.rect.contains(bx, by) }
                            if (hit != null) {
                                curOnSelect(hit.id)
                                dragMode = DragMode.MOVE
                                dragTargetId = hit.id
                                dragInitialRect = Rect(hit.rect)
                            } else {
                                dragMode = DragMode.CREATE
                                dragTargetId = null
                                dragInitialRect = null
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val cur = change.position
                            dragCurrentView = cur
                            val start = dragStartView ?: return@detectDragGestures
                            val targetId = dragTargetId
                            val initR = dragInitialRect

                            if (dragMode != DragMode.CREATE && targetId != null && initR != null) {
                                val dx = ((cur.x - start.x) / curScale).toInt()
                                val dy = ((cur.y - start.y) / curScale).toInt()
                                val minS = min(48, min(curImgW, curImgH))

                                val updated = when (dragMode) {
                                    DragMode.MOVE -> {
                                        val w = initR.width()
                                        val h = initR.height()
                                        val nl = (initR.left + dx).coerceIn(0, max(0, curImgW - w))
                                        val nt = (initR.top + dy).coerceIn(0, max(0, curImgH - h))
                                        Rect(nl, nt, nl + w, nt + h)
                                    }
                                    DragMode.HANDLE_TL -> Rect(
                                        (initR.left + dx).coerceIn(0, initR.right - minS),
                                        (initR.top + dy).coerceIn(0, initR.bottom - minS),
                                        initR.right,
                                        initR.bottom
                                    )
                                    DragMode.HANDLE_T -> Rect(
                                        initR.left,
                                        (initR.top + dy).coerceIn(0, initR.bottom - minS),
                                        initR.right,
                                        initR.bottom
                                    )
                                    DragMode.HANDLE_TR -> Rect(
                                        initR.left,
                                        (initR.top + dy).coerceIn(0, initR.bottom - minS),
                                        (initR.right + dx).coerceIn(initR.left + minS, curImgW),
                                        initR.bottom
                                    )
                                    DragMode.HANDLE_R -> Rect(
                                        initR.left,
                                        initR.top,
                                        (initR.right + dx).coerceIn(initR.left + minS, curImgW),
                                        initR.bottom
                                    )
                                    DragMode.HANDLE_BR -> Rect(
                                        initR.left,
                                        initR.top,
                                        (initR.right + dx).coerceIn(initR.left + minS, curImgW),
                                        (initR.bottom + dy).coerceIn(initR.top + minS, curImgH)
                                    )
                                    DragMode.HANDLE_B -> Rect(
                                        initR.left,
                                        initR.top,
                                        initR.right,
                                        (initR.bottom + dy).coerceIn(initR.top + minS, curImgH)
                                    )
                                    DragMode.HANDLE_BL -> Rect(
                                        (initR.left + dx).coerceIn(0, initR.right - minS),
                                        initR.top,
                                        initR.right,
                                        (initR.bottom + dy).coerceIn(initR.top + minS, curImgH)
                                    )
                                    DragMode.HANDLE_L -> Rect(
                                        (initR.left + dx).coerceIn(0, initR.right - minS),
                                        initR.top,
                                        initR.right,
                                        initR.bottom
                                    )
                                    else -> initR
                                }
                                curOnUpdate(targetId, updated)
                            }
                        },
                        onDragEnd = {
                            if (dragMode == DragMode.CREATE) {
                                val s = dragStartView
                                val e = dragCurrentView
                                if (s != null && e != null) {
                                    val x1 = viewToBmpX(s.x)
                                    val y1 = viewToBmpY(s.y)
                                    val x2 = viewToBmpX(e.x)
                                    val y2 = viewToBmpY(e.y)
                                    val r = Rect(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))
                                    if (r.width() > 30 && r.height() > 24) {
                                        curOnAdd(r)
                                    } else {
                                        curOnSelect(null)
                                    }
                                }
                            }
                            dragMode = DragMode.NONE
                            dragStartView = null
                            dragCurrentView = null
                            dragTargetId = null
                            dragInitialRect = null
                        },
                        onDragCancel = {
                            dragMode = DragMode.NONE
                            dragStartView = null
                            dragCurrentView = null
                            dragTargetId = null
                            dragInitialRect = null
                        }
                    )
                }
        ) {
            val sel = regions.firstOrNull { it.id == selectedId && it.enabled }
            if (sel != null) {
                val l = offsetX + sel.rect.left * scale
                val t = offsetY + sel.rect.top * scale
                val r = offsetX + sel.rect.right * scale
                val b = offsetY + sel.rect.bottom * scale
                val cx = (l + r) / 2f
                val cy = (t + b) / 2f

                drawRect(
                    color = Color(0xFFFF477E),
                    topLeft = Offset(l, t),
                    size = Size(r - l, b - t),
                    style = Stroke(
                        width = 3.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    )
                )

                val handles = listOf(
                    Offset(l, t), Offset(cx, t), Offset(r, t),
                    Offset(r, cy), Offset(r, b), Offset(cx, b),
                    Offset(l, b), Offset(l, cy)
                )
                handles.forEach { pt ->
                    drawCircle(color = Color.White, radius = 15f, center = pt)
                    drawCircle(color = Color(0xFFFF477E), radius = 11f, center = pt)
                }
            }

            if (dragMode == DragMode.CREATE) {
                val s = dragStartView
                val e = dragCurrentView
                if (s != null && e != null) {
                    drawRect(
                        color = Color(0xFF6C63FF).copy(alpha = 0.22f),
                        topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                        size = Size(abs(e.x - s.x), abs(e.y - s.y))
                    )
                    drawRect(
                        color = Color(0xFF6C63FF),
                        topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                        size = Size(abs(e.x - s.x), abs(e.y - s.y)),
                        style = Stroke(width = 3f)
                    )
                }
            }
        }
    }
}

private fun expandRectByRatio(rect: Rect, ratio: Float, imgW: Int, imgH: Int): Rect {
    val dx = (rect.width() * ratio * 0.5f).toInt().coerceAtLeast(10)
    val dy = (rect.height() * ratio * 0.5f).toInt().coerceAtLeast(10)
    return Rect(
        (rect.left - dx).coerceIn(0, imgW),
        (rect.top - dy).coerceIn(0, imgH),
        (rect.right + dx).coerceIn(0, imgW),
        (rect.bottom + dy).coerceIn(0, imgH)
    )
}

private fun loadBitmap(context: android.content.Context, uri: Uri, maxSide: Int = 2800): Bitmap? {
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

        if (max(raw.width, raw.height) <= maxSide) return raw
        val ratio = maxSide.toFloat() / max(raw.width, raw.height)
        Bitmap.createScaledBitmap(raw, (raw.width * ratio).toInt(), (raw.height * ratio).toInt(), true)
    }.getOrNull()
}
