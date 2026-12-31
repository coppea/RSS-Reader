package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import cn.coppea.rssreader.core.ui.UnsavedChangesLeaveGuard
import cn.coppea.rssreader.core.ui.blockSwipeBack
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton

private val TRANSLATE_PROVIDERS = listOf("bilibili", "shared", "custom")
private val TRANSLATE_PROVIDER_LABELS = persistentListOf("B站免费", "复用总结", "自定义")
private val BILI_MODELS = listOf("Index-Translate-9B", "Index-Translate-2B", "Index-Translate-35B-A3B")
private val BILI_MODEL_LABELS = persistentListOf(
    "Index-Translate-9B（均衡）",
    "Index-Translate-2B（极速）",
    "Index-Translate-35B-A3B（高质量）",
)
private val TARGET_LANGS = listOf("zh-CN", "zh-TW", "en", "ja")
private val TARGET_LANG_LABELS = persistentListOf("简体中文", "繁體中文", "English", "日本語")
private val DISPLAY_MODES = listOf("bilingual", "translated")
private val DISPLAY_MODE_LABELS = persistentListOf("双语对照", "仅译文")

@Composable
fun AiSettingsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var testingSummary by remember { mutableStateOf(false) }
    var testingTranslate by remember { mutableStateOf(false) }
    var summaryTestResult by remember { mutableStateOf<AiTestResultDto?>(null) }
    var translateTestResult by remember { mutableStateOf<AiTestResultDto?>(null) }
    var errorTitle by remember { mutableStateOf("操作失败") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorRetry by remember { mutableStateOf<(() -> Unit)?>(null) }

    var summaryBaseUrl by remember { mutableStateOf("") }
    var summaryApiKey by remember { mutableStateOf("") }
    var summaryKeyPreview by remember { mutableStateOf("") }
    var clearSummaryKey by remember { mutableStateOf(false) }
    var summaryModels by remember { mutableStateOf("") }
    var summaryPromptExtra by remember { mutableStateOf("") }
    var summaryBackground by remember { mutableStateOf(false) }

    var translateProvider by remember { mutableStateOf("bilibili") }
    var translateBaseUrl by remember { mutableStateOf("https://index-translate.bilibili.com/v1") }
    var translateApiKey by remember { mutableStateOf("") }
    var translateKeyPreview by remember { mutableStateOf("") }
    var clearTranslateKey by remember { mutableStateOf(false) }
    var translateModel by remember { mutableStateOf("Index-Translate-9B") }
    var targetLang by remember { mutableStateOf("zh-CN") }
    var defaultDisplay by remember { mutableStateOf("bilingual") }

    // 已加载/已保存的表单快照，用来判断是否有未保存的修改
    var baseline by remember { mutableStateOf<UpdateAiSettingsInput?>(null) }
    var showLeaveConfirm by remember { mutableStateOf(false) }

    fun currentInput(): UpdateAiSettingsInput = UpdateAiSettingsInput(
        summaryBaseUrl = summaryBaseUrl.trim(),
        summaryApiKey = summaryApiKey.trim().takeIf { it.isNotEmpty() },
        clearSummaryApiKey = clearSummaryKey,
        summaryModels = summaryModels.trim(),
        summaryPromptExtra = summaryPromptExtra.trim(),
        summaryBackground = summaryBackground,
        translateProvider = translateProvider,
        translateBaseUrl = translateBaseUrl.trim(),
        translateApiKey = translateApiKey.trim().takeIf { it.isNotEmpty() },
        clearTranslateApiKey = clearTranslateKey,
        translateModel = translateModel.trim(),
        targetLang = targetLang,
        defaultTranslateDisplay = defaultDisplay,
    )

    fun applyLoaded(s: AiSettingsPublicDto) {
        summaryBaseUrl = s.summaryBaseUrl
        summaryKeyPreview = if (s.summaryHasApiKey) s.summaryApiKeyPreview.ifBlank { "已配置" } else ""
        summaryApiKey = ""
        clearSummaryKey = false
        summaryModels = s.summaryModels
        summaryPromptExtra = s.summaryPromptExtra
        summaryBackground = s.summaryBackground
        translateProvider = s.translateProvider
        translateBaseUrl = s.translateBaseUrl
        translateKeyPreview = if (s.translateHasApiKey) s.translateApiKeyPreview.ifBlank { "已配置" } else ""
        translateApiKey = ""
        clearTranslateKey = false
        translateModel = s.translateModel
        targetLang = s.targetLang
        defaultDisplay = s.defaultTranslateDisplay
    }

    suspend fun loadCurrent() {
        loading = true
        errorMessage = null
        errorRetry = null
        store.loadAiSettings()
            .onSuccess { applyLoaded(it) }
            .onFailure { err ->
                errorTitle = "读取 AI 配置失败"
                errorMessage = err.message ?: "读取 AI 配置失败"
                errorRetry = { scope.launch { loadCurrent() } }
            }
        baseline = currentInput()
        loading = false
    }

    LaunchedEffect(Unit) {
        loadCurrent()
    }

    suspend fun saveCurrent(showToastAndPop: Boolean): Boolean {
        if (saving) return false
        saving = true
        errorMessage = null
        errorRetry = null
        val input = currentInput()
        val result = store.saveAiSettings(input)
        saving = false
        return result.fold(
            onSuccess = {
                applyLoaded(it)
                baseline = currentInput()
                if (showToastAndPop) {
                    toast.show("已保存 AI 配置")
                    onSaved()
                }
                true
            },
            onFailure = { err ->
                errorTitle = "保存失败"
                errorMessage = err.message ?: "保存失败"
                errorRetry = { scope.launch { saveCurrent(showToastAndPop = false) } }
                false
            },
        )
    }

    val dirty = !loading && baseline != null && currentInput() != baseline
    val requestLeave: () -> Unit = { showLeaveConfirm = true }

    FeatureSettingsScaffold(
        title = "AI 总结与翻译",
        modifier = if (dirty) Modifier.blockSwipeBack() else Modifier,
        navigationIcon = {
            MochiBackButton(
                history = if (dirty) null else backTitle,
                onClick = if (dirty) requestLeave else null,
            )
        },
        actions = {
            MochiBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = { scope.launch { saveCurrent(showToastAndPop = true) } },
                enabled = !saving && !loading && dirty,
                navId = "ai.settings.save",
            )
        },
    ) {
        if (loading) {
            MochiListSection {
                MochiListRow(title = "正在读取 AI 配置…", loading = true)
            }
            return@FeatureSettingsScaffold
        }

        MochiListSection(
            header = "总结通道（OpenAI 兼容）",
            footer = "多个模型可用英文逗号分隔，调用失败时服务端会自动顺延回退。",
        ) {
            MochiListTextFieldRow(
                label = "接口",
                value = summaryBaseUrl,
                onValueChange = { summaryBaseUrl = it },
                placeholder = "https://api.openai.com/v1",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            MochiListTextFieldRow(
                label = "Key",
                value = summaryApiKey,
                onValueChange = {
                    summaryApiKey = it
                    if (it.isNotBlank()) clearSummaryKey = false
                },
                placeholder = if (summaryKeyPreview.isNotBlank() && !clearSummaryKey) "已保存：$summaryKeyPreview" else "留空保持不变",
                secure = true,
            )
            if (summaryKeyPreview.isNotBlank() && !clearSummaryKey) {
                MochiListButton(
                    text = "清空已存总结 Key",
                    destructive = true,
                    onClick = { clearSummaryKey = true },
                )
            }
            MochiListTextFieldRow(
                label = "模型",
                value = summaryModels,
                onValueChange = { summaryModels = it },
                placeholder = "gpt-4o-mini, deepseek-chat",
            )
            MochiListTextFieldRow(
                label = "提示词",
                value = summaryPromptExtra,
                onValueChange = { summaryPromptExtra = it },
                placeholder = "可选附加总结要求",
            )
            MochiListRow(
                title = "摘要补充背景知识",
                subtitle = "在摘要与作者立场后另附一行模型常识背景，可能不准确，默认关闭",
                trailing = {
                    MochiSwitch(
                        checked = summaryBackground,
                        onCheckedChange = { summaryBackground = it },
                    )
                },
            )
            MochiListButton(
                text = if (testingSummary) "正在测试总结通道…" else "保存并测试总结通道",
                onClick = {
                    if (testingSummary || saving) return@MochiListButton
                    testingSummary = true
                    summaryTestResult = null
                    scope.launch {
                        try {
                            if (!saveCurrent(showToastAndPop = false)) return@launch
                            store.testAiChannel("summary")
                                .onSuccess { res ->
                                    summaryTestResult = res
                                    if (res.ok) {
                                        toast.show("总结通道正常", subtitle = "${res.model.orEmpty()} ${res.latencyMs}ms")
                                    } else {
                                        toast.show("总结通道失败", subtitle = res.error)
                                    }
                                }
                                .onFailure { err ->
                                    summaryTestResult = AiTestResultDto(
                                        ok = false,
                                        channel = "summary",
                                        error = err.message ?: "测试失败",
                                    )
                                    toast.show("测试失败", subtitle = err.message)
                                }
                        } finally {
                            testingSummary = false
                        }
                    }
                },
            )
            summaryTestResult?.let { res ->
                MochiListRow(
                    title = if (res.ok) "通道正常" else "通道测试失败",
                    subtitle = if (res.ok) {
                        "${res.model.orEmpty()} (${res.latencyMs}ms) ${res.sample.orEmpty()}".trim()
                    } else {
                        res.error.orEmpty()
                    },
                )
            }
        }

        MochiListSection(
            header = "翻译通道",
            footer = "默认使用 B 站免费 Index-Translate-9B 接口，无需 API Key。",
        ) {
            MochiListPickerRow(
                title = "服务来源",
                options = TRANSLATE_PROVIDER_LABELS,
                selectedIndex = TRANSLATE_PROVIDERS.indexOf(translateProvider).coerceAtLeast(0),
                onSelect = { idx ->
                    val next = TRANSLATE_PROVIDERS.getOrElse(idx) { "bilibili" }
                    translateProvider = next
                    if (next == "bilibili") {
                        translateBaseUrl = "https://index-translate.bilibili.com/v1"
                        if (translateModel !in BILI_MODELS) {
                            translateModel = "Index-Translate-9B"
                        }
                    }
                },
            )
            if (translateProvider == "bilibili") {
                MochiListPickerRow(
                    title = "翻译模型",
                    options = BILI_MODEL_LABELS,
                    selectedIndex = BILI_MODELS.indexOf(translateModel).takeIf { it >= 0 } ?: 0,
                    onSelect = { idx -> translateModel = BILI_MODELS.getOrElse(idx) { "Index-Translate-9B" } },
                )
            }
            if (translateProvider == "custom") {
                MochiListTextFieldRow(
                    label = "接口",
                    value = translateBaseUrl,
                    onValueChange = { translateBaseUrl = it },
                    placeholder = "https://example.com/v1",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                MochiListTextFieldRow(
                    label = "Key",
                    value = translateApiKey,
                    onValueChange = {
                        translateApiKey = it
                        if (it.isNotBlank()) clearTranslateKey = false
                    },
                    placeholder = if (translateKeyPreview.isNotBlank() && !clearTranslateKey) "已保存：$translateKeyPreview" else "可选",
                    secure = true,
                )
                if (translateKeyPreview.isNotBlank() && !clearTranslateKey) {
                    MochiListButton(
                        text = "清空已存翻译 Key",
                        destructive = true,
                        onClick = { clearTranslateKey = true },
                    )
                }
                MochiListTextFieldRow(
                    label = "模型",
                    value = translateModel,
                    onValueChange = { translateModel = it },
                    placeholder = "Index-Translate-9B",
                )
            }
            MochiListPickerRow(
                title = "目标语言",
                options = TARGET_LANG_LABELS,
                selectedIndex = TARGET_LANGS.indexOf(targetLang).coerceAtLeast(0),
                onSelect = { idx -> targetLang = TARGET_LANGS.getOrElse(idx) { "zh-CN" } },
            )
            MochiListPickerRow(
                title = "默认样式",
                options = DISPLAY_MODE_LABELS,
                selectedIndex = DISPLAY_MODES.indexOf(defaultDisplay).coerceAtLeast(0),
                onSelect = { idx -> defaultDisplay = DISPLAY_MODES.getOrElse(idx) { "bilingual" } },
            )
            MochiListButton(
                text = if (testingTranslate) "正在测试翻译通道…" else "保存并测试翻译通道",
                onClick = {
                    if (testingTranslate || saving) return@MochiListButton
                    testingTranslate = true
                    translateTestResult = null
                    scope.launch {
                        try {
                            if (!saveCurrent(showToastAndPop = false)) return@launch
                            store.testAiChannel("translate")
                                .onSuccess { res ->
                                    translateTestResult = res
                                    if (res.ok) {
                                        toast.show("翻译通道正常", subtitle = "${res.model.orEmpty()} ${res.latencyMs}ms")
                                    } else {
                                        toast.show("翻译通道失败", subtitle = res.error)
                                    }
                                }
                                .onFailure { err ->
                                    translateTestResult = AiTestResultDto(
                                        ok = false,
                                        channel = "translate",
                                        error = err.message ?: "测试失败",
                                    )
                                    toast.show("测试失败", subtitle = err.message)
                                }
                        } finally {
                            testingTranslate = false
                        }
                    }
                },
            )
            translateTestResult?.let { res ->
                MochiListRow(
                    title = if (res.ok) "通道正常" else "通道测试失败",
                    subtitle = if (res.ok) {
                        "${res.model.orEmpty()} (${res.latencyMs}ms) ${res.sample.orEmpty()}".trim()
                    } else {
                        res.error.orEmpty()
                    },
                )
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            SettingsErrorRow(
                title = errorTitle,
                message = errorMessage.orEmpty(),
                onRetry = errorRetry,
            )
        }
    }

    UnsavedChangesLeaveGuard(
        dirty = dirty,
        confirmVisible = showLeaveConfirm,
        onConfirmVisibleChange = { showLeaveConfirm = it },
        onDiscard = onSaved,
    )
}
