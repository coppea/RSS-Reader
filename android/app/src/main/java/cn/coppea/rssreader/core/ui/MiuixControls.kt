package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.LocaleList
import java.util.Locale
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.TextFieldPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference

/**
 * B2（开关与输入）迁到 miuix 的三个薄封装。
 *
 * 这三处不是「加一层抽象」的爱好，而是各有必须收口的转换：
 * - 文本行：miuix 用 `TextFieldState`（新状态式输入），这里把外部的 `value/onValueChange` 与它双向同步；
 *   密码行：0.9.5-rc08 既没有 `SecureTextFieldPreference` 也没有 `SecureTextField`（main 才加），
 *   退回基础 `TextField` + 只影响显示的掩码 `OutputTransformation`（真值仍在 state 里，长度不变、光标映射不偏）；
 * - 选择行：用 `WindowDropdownPreference`（窗口级渲染，不依赖 miuix `Scaffold` 的 popup host）。
 *   `Overlay*Preference` 需要 `Scaffold` 祖先提供 `MiuixPopupHost`，B5 壳层迁移前各页还是 Mochi 脚手架，
 *   用 Overlay 变体弹出内容不会渲染；
 * - 搜索框：`InputField` 的展开态需要外部持有，这里收成「常驻可见」的搜索框。
 */

/** 显示层掩码：每字符一个圆点，长度不变，不改写 state 里的真实文本。 */
private val MaskOutputTransformation = OutputTransformation {
    if (length > 0) replace(0, length, "•".repeat(length))
}

/**
 * URL 类输入框（订阅地址、服务器地址、AI 接口地址等）共用的键盘选项。
 *
 * 只有 `KeyboardType.Uri` 时真机（微信输入法中文模式）仍会把字母拼进拼音候选条、
 * 需手点候选才上屏（K90 实测 inputType=0x208011 一样复现）。补两个提示：
 * - `autoCorrectEnabled = false` → `TYPE_TEXT_FLAG_NO_SUGGESTIONS`，关掉联想；
 * - `hintLocales = en` → `EditorInfo.hintLocales`，提示输入法对该字段自动切英文。
 */
val AppUrlKeyboardOptions = KeyboardOptions(
    keyboardType = KeyboardType.Uri,
    autoCorrectEnabled = false,
    capitalization = KeyboardCapitalization.None,
    hintLocales = LocaleList(Locale.forLanguageTag("en")),
)

/** 文本输入行：`value` 为真源，输入框内改动实时回写 `onValueChange`；`secure = true` 时显示掩码。 */
@Composable
fun MiuixTextFieldRow(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    secure: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val state = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    // 外部值 → 输入框（异步加载、保存后回写、过滤后的修正值等）。
    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.edit { replace(0, length, value) }
        }
    }
    // 输入框 → 外部值。
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != currentValue) currentOnValueChange(text)
        }
    }

    if (secure) {
        // 基础 TextField 是胶囊输入框而非设置行：标题浮在胶囊内，提示文案不入界面（rc08 无密码行组件）。
        // keyboardType=Password 让输入法按密码字段处理（无联想、无候选、直接上屏）：
        // 只靠 OutputTransformation 打码时 IME 仍把该框当普通文本框，中文输入法会把字母先拼成候选，
        // 真机表现为「打了字不上屏 / 调不动输入法」（Token、AI Key 都走这条）。调用方显式指定其它类型时保留。
        // 注意默认 KeyboardOptions 的 keyboardType 是 Unspecified（不是 Text），两种都要换成 Password，
        // 否则传下去仍是 Unspecified → 最终按 Text 处理（V2.64 只判断 Text 没生效，真机 inputType=0x208001）。
        val secureKeyboardOptions = if (
            keyboardOptions.keyboardType == KeyboardType.Text ||
                keyboardOptions.keyboardType == KeyboardType.Unspecified
        ) {
            KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
        } else {
            keyboardOptions
        }
        TextField(
            state = state,
            modifier = modifier,
            label = title,
            enabled = enabled,
            keyboardOptions = secureKeyboardOptions,
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = MaskOutputTransformation,
        )
    } else {
        TextFieldPreference(
            state = state,
            title = title,
            modifier = modifier,
            placeholder = placeholder,
            enabled = enabled,
            keyboardOptions = keyboardOptions,
        )
    }
}

/** 下拉选择行：点按在窗口级弹出选项列表，选中回调下标。 */
@Composable
fun MiuixPickerRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    WindowDropdownPreference(
        items = options,
        selectedIndex = selectedIndex,
        title = title,
        modifier = modifier,
        enabled = enabled,
        onSelectedIndexChange = onSelect,
    )
}

/** 常驻搜索框：胶囊输入框 + 清除按钮；展开态由内部持有，点击聚焦即展开，不自动抢焦点。 */
@Composable
fun MiuixSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: (String) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    InputField(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = onSearch,
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
        label = placeholder,
    )
}
