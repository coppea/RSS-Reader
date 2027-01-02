package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSegmentedControl
import cn.coppea.rssreader.core.ui.AppSheetState
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixIconButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.MiuixSheet
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import kotlinx.collections.immutable.toImmutableList
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ArticleTranslateSheet(
    state: AppSheetState,
    translateMode: AiTranslateMode,
    translating: Boolean,
    translateDone: Int,
    translateTotal: Int,
    hasTranslatedBlocks: Boolean,
    translateError: String?,
    onSelectMode: (AiTranslateMode) -> Unit,
    onStopTranslate: () -> Unit,
    onRetranslate: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    MiuixSheet(
        state = state,
        title = "双语翻译",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(bottom = 20.dp),
        ) {
            MiuixListSection {
                MiuixListRow(
                    title = "翻译状态",
                    subtitle = when {
                        translating -> "正在翻译 $translateDone/$translateTotal"
                        !translateError.isNullOrBlank() -> "翻译失败"
                        translateTotal > 0 && translateDone < translateTotal -> "已停止，已译 $translateDone/$translateTotal"
                        hasTranslatedBlocks -> "已翻译，可切换原文、双语或译文"
                        else -> "选择下方模式开始翻译"
                    },
                    leading = { AppIcon("layers", size = 18.dp) },
                    trailing = {
                        if (translating) {
                            MiuixIconButton(
                                onClick = onStopTranslate,
                                modifier = Modifier.semantics { contentDescription = "停止翻译" },
                            ) {
                                AppIcon("square", size = 15.dp, tint = cs.error)
                            }
                        } else if (hasTranslatedBlocks) {
                            MiuixIconButton(
                                onClick = onRetranslate,
                                modifier = Modifier.semantics { contentDescription = "重新翻译全文" },
                            ) {
                                AppIcon("refresh-cw", size = 17.dp)
                            }
                        }
                    },
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    AppSegmentedControl(
                        selectedIndex = AiTranslateMode.entries.indexOf(translateMode),
                        onSelect = { idx ->
                            val target = AiTranslateMode.entries.getOrElse(idx) { AiTranslateMode.ORIGINAL }
                            onSelectMode(target)
                        },
                        items = AiTranslateMode.entries.map { it.label }.toImmutableList(),
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (!translateError.isNullOrBlank()) {
                SettingsErrorRow(
                    title = "翻译失败",
                    message = translateError,
                    onRetry = onRetranslate,
                )
            }
        }
    }
}

@Composable
internal fun ArticleAppearanceSheet(
    state: AppSheetState,
    fontSizeSp: Int,
    lineHeight: Float,
    onFontSizeChange: (Int) -> Unit,
    onLineHeightChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val lineHeightIndex = ReaderPrefs.lineHeightIndex(lineHeight)
    val lineHeightLabel = ReaderPrefs.LINE_HEIGHT_LABELS.getOrElse(lineHeightIndex) { "舒适" }
    val isDefault = fontSizeSp == ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP &&
        lineHeightIndex == ReaderPrefs.lineHeightIndex(ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT)

    MiuixSheet(
        state = state,
        title = "排版外观",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(bottom = 20.dp),
        ) {
            MiuixListSection(header = "文字排版") {
                MiuixListRow(
                    title = "字号",
                    subtitle = "${fontSizeSp}sp",
                    trailing = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                text = "A-",
                                onClick = {
                                    onFontSizeChange((fontSizeSp - 1).coerceAtLeast(ReaderPrefs.MIN_ARTICLE_FONT_SIZE_SP))
                                },
                                enabled = fontSizeSp > ReaderPrefs.MIN_ARTICLE_FONT_SIZE_SP,
                                colors = ButtonDefaults.textButtonColors(),
                            )
                            TextButton(
                                text = "A+",
                                onClick = {
                                    onFontSizeChange((fontSizeSp + 1).coerceAtMost(ReaderPrefs.MAX_ARTICLE_FONT_SIZE_SP))
                                },
                                enabled = fontSizeSp < ReaderPrefs.MAX_ARTICLE_FONT_SIZE_SP,
                                colors = ButtonDefaults.textButtonColors(),
                            )
                        }
                    },
                )
                MiuixListRow(
                    title = "行距",
                    trailing = { MiuixListTrailingValue(lineHeightLabel) },
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    AppSegmentedControl(
                        selectedIndex = lineHeightIndex,
                        onSelect = { idx ->
                            val next = ReaderPrefs.LINE_HEIGHT_OPTIONS.getOrElse(idx) {
                                ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT
                            }
                            onLineHeightChange(next)
                        },
                        items = ReaderPrefs.LINE_HEIGHT_LABELS,
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (!isDefault) {
                    MiuixListButton(
                        text = "恢复默认排版",
                        onClick = onReset,
                        centered = true,
                    )
                }
            }
        }
    }
}
