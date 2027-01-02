package com.easytier.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassTier
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Document(val title: String, val file: String)

@Composable
private fun <R> readNotice(file: String, parse: (String) -> R): Result<R>? {
    val assets = LocalContext.current.assets
    return produceState<Result<R>?>(null, assets, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                parse(assets.open("licenses/$file").bufferedReader().use { it.readText() })
            }
        }
    }.value
}

@Composable
internal fun LicensesPage(langZh: Boolean, onBack: () -> Unit) {
    val colors = currentColors()
    val inventory = readNotice(MAVEN_NOTICE, ::licenseInventory)
    val entries = inventory?.getOrNull().orEmpty()
    var document by remember { mutableStateOf<Document?>(null) }
    val context = LocalContext.current
    val loading = T("正在加载…", "Loading…", langZh)
    val failed = T("无法读取随包声明", "Unable to read bundled notice", langZh)

    fun openLink(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: RuntimeException) {
            Toast.makeText(context, T("无法打开链接", "Cannot open link", langZh), Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().background(settingsPageBackdrop(colors))
        .padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().orbitGlassCard(tier = GlassTier.SECONDARY)
                .clickable(onClick = onBack).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("‹", color = colors.accent, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(
                T("开源软件声明", "Open Source Software Notice", langZh),
                color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(10.dp))
        TableRow(
            T("名称", "Name", langZh), T("许可证", "License", langZh),
            T("是否经过修改", "Modified?", langZh)
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 100.dp)) {
            if (entries.isEmpty()) item {
                Text(if (inventory == null) loading else failed, color = colors.textSecondary)
            }
            itemsIndexed(entries, key = { _, entry -> entry.coordinate ?: entry.name }) { index, entry ->
                TableRow(
                    entry.name, entry.license,
                    if (entry.modified) T("是", "Yes", langZh) else T("否", "No", langZh),
                    index, onName = { openLink(entry.homepage) },
                    onLicense = licenseUrl(entry.license)?.let { url -> { openLink(url) } }
                )
            }
            item {
                NoticeButton(onClick = { licenseUrl("GPL-3.0-only")?.let { url -> openLink(url) } }) {
                    Text("Orbit · GPL-3.0-only", color = linkBlue())
                }
            }
            item {
                val sources = T("对应源码与构建说明", "Source and build instructions", langZh)
                NoticeButton(onClick = { document = Document(sources, SOURCE_NOTICE) }) {
                    Text(sources, color = linkBlue())
                }
            }
            item {
                NoticeButton(onClick = { document = Document("Orbit · NOTICE", "NOTICE.txt") }) {
                    Text("Orbit · NOTICE", color = linkBlue())
                }
            }
            items(listOf("glass-NOTICE.txt", "liquid-glass-NOTICE.txt", MAVEN_NOTICE)) { file ->
                NoticeButton(onClick = { document = Document(file, file) }) {
                    Text(file, color = linkBlue())
                }
            }
        }
    }

    document?.let { doc ->
        val result = readNotice(doc.file) { it }
        Reader(doc.title, result?.getOrNull() ?: if (result == null) loading else failed, langZh,
            onClose = { document = null })
    }
}

@Composable
private fun NoticeButton(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    TextButton(
        modifier = Modifier.padding(top = 8.dp).orbitGlassCard(tier = GlassTier.SUBTLE),
        onClick = onClick,
        content = content
    )
}

@Composable
private fun linkBlue() = if (LocalIsDarkTheme.current) Color(0xFFB0D5FF) else Color(0xFF003773)

@Composable
private fun TableRow(
    name: String, license: String, modified: String, index: Int = -1,
    onName: (() -> Unit)? = null, onLicense: (() -> Unit)? = null
) {
    val colors = currentColors()
    val header = index < 0
    // Tint only visible rows, without a separate blur pass for each cell.
    val dark = LocalIsDarkTheme.current
    val background = when {
        header -> if (dark) Color(0xD539404D) else Color(0xD5D4DEED)
        index % 2 == 1 -> if (dark) Color(0xBD242933) else Color(0xBDE9EFF7)
        else -> if (dark) Color(0xA6101218) else Color(0xA6FFFFFF)
    }
    val grid = colors.textPrimary.copy(alpha = 0.30f)
    Row(
        Modifier.fillMaxWidth().background(background).height(IntrinsicSize.Min).drawBehind {
            drawLine(grid, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f))
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        @Composable
        fun Cell(label: String, weight: Float, click: (() -> Unit)?, first: Boolean = false) {
            val left = first && !header
            Box(
                Modifier.weight(weight).fillMaxHeight().drawBehind {
                    if (!first) drawLine(grid, Offset(0.5f, 0f), Offset(0.5f, size.height))
                }.then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
                    .heightIn(min = 48.dp).padding(horizontal = 5.dp, vertical = 6.dp),
                contentAlignment = if (left) Alignment.CenterStart else Alignment.Center
            ) {
                Text(
                    label, color = if (click == null) colors.textPrimary else linkBlue(),
                    fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
                    textAlign = if (left) TextAlign.Start else TextAlign.Center,
                    maxLines = if (left) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Cell(name, 46f, onName, first = true)
        Cell(license, 29f, onLicense)
        Cell(modified, 25f, null)
    }
}

@Composable
private fun Reader(
    title: String, body: String, langZh: Boolean, onClose: () -> Unit
) {
    val colors = currentColors()
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = colors.surface,
        title = { Text(title, color = colors.textPrimary, fontSize = 16.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(body, color = colors.textPrimary, fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(T("关闭", "Close", langZh), color = linkBlue()) }
        }
    )
}
