package cn.coppea.rssreader.feature.rss

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OpmlSettingsScreen(
    store: RssStore,
    toast: AppToastState,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var importing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            try {
                val xml = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (xml.isNullOrBlank()) {
                    toast.show("无法读取 OPML 文件")
                    return@launch
                }
                store.importOpml(xml)
                    .onSuccess { res ->
                        toast.show("OPML 导入完成", subtitle = "新增 ${res.added}，跳过 ${res.skipped}")
                    }
                    .onFailure { toast.show("OPML 导入失败", subtitle = it.message) }
            } finally {
                importing = false
            }
        }
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri ->
        if (uri == null || exporting) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            try {
                store.exportOpml()
                    .onSuccess { xml ->
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                                    it.write(xml)
                                } != null
                            }.getOrDefault(false)
                        }
                        toast.show(if (ok) "已导出 OPML 文件" else "写入文件失败")
                    }
                    .onFailure { toast.show("导出失败", subtitle = it.message) }
            } finally {
                exporting = false
            }
        }
    }

    FeatureSettingsScaffold(
        title = "OPML 订阅迁移",
        navigationIcon = { MiuixBackButton() },
    ) {
        MiuixListSection(
            header = "导入与导出",
            footer = "可通过标准 OPML 文件批量导入或备份订阅源列表。",
        ) {
            MiuixListButton(
                text = if (importing) "正在导入 OPML…" else "导入 OPML 文件",
                onClick = {
                    if (importing || exporting) return@MiuixListButton
                    runCatching {
                        importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                    }.onFailure { err ->
                        toast.show("无法打开文件选择器", subtitle = err.message)
                    }
                },
            )
            MiuixListButton(
                text = if (exporting) "正在导出 OPML…" else "导出 OPML 文件",
                onClick = {
                    if (importing || exporting) return@MiuixListButton
                    runCatching {
                        exportOpmlLauncher.launch("rss-reader-feeds.xml")
                    }.onFailure { err ->
                        toast.show("无法打开文件选择器", subtitle = err.message)
                    }
                },
            )
        }
    }
}
