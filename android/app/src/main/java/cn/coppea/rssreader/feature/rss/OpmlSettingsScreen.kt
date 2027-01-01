package cn.coppea.rssreader.feature.rss

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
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
    backTitle: (String) -> String,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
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
        }
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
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
        }
    }

    FeatureSettingsScaffold(
        title = "OPML 订阅迁移",
        navigationIcon = { MiuixBackButton(history = backTitle) },
    ) {
        MiuixListSection(
            header = "OPML 订阅迁移",
            footer = "可通过标准 OPML 文件批量导入或备份订阅源列表。",
        ) {
            MiuixListButton(
                text = "导入 OPML 文件",
                onClick = {
                    importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                },
            )
            MiuixListButton(
                text = "导出 OPML 文件",
                onClick = {
                    exportOpmlLauncher.launch("rss-reader-feeds.opml")
                },
            )
        }
    }
}
