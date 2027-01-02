package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.TextFieldPreference
import top.yukonga.miuix.kmp.preference.TextFieldPreferenceDefaults
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B2（开关与输入）迁到 miuix 的三个薄封装。
 *
 * 这三处不是「加一层抽象」的爱好，而是各有必须收口的转换：
 * - 文本行：miuix 用 `TextFieldState`（新状态式输入），这里把外部的 `value/onValueChange` 与它双向同步；
 *   密码行：0.9.5-rc08 还没有 `SecureTextFieldPreference`，这里自建与 `TextFieldPreference`
 *   对齐的 `SecureTextFieldPreferenceRow`（`BasicSecureTextField` + 内存态 `TextFieldState` +
 *   placeholder + 显隐切换按钮），避免退回灰底胶囊输入框；
 * - 选择行：用 `WindowDropdownPreference`（窗口级渲染，不依赖 miuix `Scaffold` 的 popup host）。
 *   `Overlay*Preference` 需要 `Scaffold` 祖先提供 `MiuixPopupHost`，B5 壳层迁移前各页还是 Mochi 脚手架，
 *   用 Overlay 变体弹出内容不会渲染；
 * - 搜索框：`InputField` 的展开态需要外部持有，这里收成「常驻可见」的搜索框。
 */

/**
 * 密码字段键盘选项：当调用方未指定或使用普通文本类型时，强制切到 `KeyboardType.Password` 并关闭自动纠错，
 * 避免中文输入法先拼候选导致 Token / AI Key 无法直接上屏。
 */
internal fun resolveSecureKeyboardOptions(keyboardOptions: KeyboardOptions): KeyboardOptions =
    if (
        keyboardOptions.keyboardType == KeyboardType.Text ||
            keyboardOptions.keyboardType == KeyboardType.Unspecified
    ) {
        KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
    } else {
        keyboardOptions
    }

/** 文本输入行：`value` 为真源，输入框内改动实时回写 `onValueChange`；`secure = true` 时渲染密码设置行。 */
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
    // 密码值只保存在内存中，避免 rememberTextFieldState 写入 savedInstanceState。
    val state = if (secure) {
        remember { TextFieldState(initialText = value) }
    } else {
        rememberTextFieldState(initialText = value)
    }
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
        SecureTextFieldPreferenceRow(
            state = state,
            title = title,
            modifier = modifier,
            placeholder = placeholder,
            enabled = enabled,
            keyboardOptions = resolveSecureKeyboardOptions(keyboardOptions),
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

/** 对齐 miuix `TextFieldPreference` 观感与布局的密码设置行（支持 placeholder 与显隐切换）。 */
@Composable
private fun SecureTextFieldPreferenceRow(
    state: TextFieldState,
    title: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val titleColor = BasicComponentDefaults.titleColor()
    val colors = TextFieldPreferenceDefaults.textFieldPreferenceColors()
    val insideMargin = BasicComponentDefaults.InsideMargin
    val textColor = if (enabled) colors.textColor else colors.disabledTextColor
    val placeholderColor = if (enabled) colors.placeholderColor else colors.disabledPlaceholderColor
    val resolvedTitleColor = if (enabled) titleColor.color else titleColor.disabledColor

    val layoutDirection = LocalLayoutDirection.current
    val textAlign = if (layoutDirection == LayoutDirection.Ltr) TextAlign.Right else TextAlign.Left
    val textStyle = MiuixTheme.textStyles.headline1.copy(
        color = textColor,
        fontWeight = FontWeight.Medium,
        textAlign = textAlign,
    )
    val rowMargin = remember(insideMargin, layoutDirection) {
        PaddingValues(
            start = insideMargin.calculateStartPadding(layoutDirection),
            top = insideMargin.calculateTopPadding(),
            end = 4.dp,
            bottom = insideMargin.calculateBottomPadding(),
        )
    }
    var revealed by remember { mutableStateOf(false) }

    BasicSecureTextField(
        state = state,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        cursorBrush = remember(colors.cursorColor) { SolidColor(colors.cursorColor) },
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        decorator = { innerTextField ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                SecureTextFieldPreferenceLayout(
                    insideMargin = rowMargin,
                    modifier = Modifier.weight(1f),
                    title = {
                        Text(
                            text = title,
                            fontSize = MiuixTheme.textStyles.headline1.fontSize,
                            fontWeight = FontWeight.Medium,
                            color = resolvedTitleColor,
                        )
                    },
                    textField = {
                        if (placeholder.isNotEmpty() && state.text.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = textStyle,
                                color = placeholderColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    },
                )
                IconButton(
                    onClick = { revealed = !revealed },
                    enabled = enabled,
                    modifier = Modifier.padding(end = 5.dp),
                    minWidth = 40.dp,
                    minHeight = 40.dp,
                ) {
                    AppIcon(
                        name = if (revealed) "eye-off" else "eye",
                        size = 18.dp,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        contentDescription = if (revealed) "隐藏内容" else "显示内容",
                    )
                }
            }
        },
    )
}

/** 标题最多占行宽一半，其余宽度留给右对齐的输入框（与 miuix `TextFieldPreferenceLayout` 一致）。 */
@Composable
private fun SecureTextFieldPreferenceLayout(
    insideMargin: PaddingValues,
    title: @Composable () -> Unit,
    textField: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            Box { title() }
            Box(contentAlignment = Alignment.CenterEnd, propagateMinConstraints = true) { textField() }
        },
        modifier = modifier
            .heightIn(min = 56.dp)
            .padding(insideMargin),
    ) { (titleMeasurable, textFieldMeasurable), constraints ->
        val spacing = 13.dp.roundToPx()
        val horizontalMargin = insideMargin.calculateLeftPadding(layoutDirection).roundToPx() +
            insideMargin.calculateRightPadding(layoutDirection).roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)

        val titlePlaceable: Placeable
        val textFieldPlaceable: Placeable
        if (constraints.hasBoundedWidth) {
            val titleMaxWidth = ((constraints.maxWidth + horizontalMargin) / 2).coerceAtMost(constraints.maxWidth)
            titlePlaceable = titleMeasurable.measure(looseConstraints.copy(maxWidth = titleMaxWidth))
            val textFieldWidth = (constraints.maxWidth - titlePlaceable.width - spacing).coerceAtLeast(0)
            textFieldPlaceable = textFieldMeasurable.measure(
                looseConstraints.copy(minWidth = textFieldWidth, maxWidth = textFieldWidth),
            )
        } else {
            titlePlaceable = titleMeasurable.measure(looseConstraints)
            textFieldPlaceable = textFieldMeasurable.measure(looseConstraints)
        }

        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            maxOf(
                titlePlaceable.width + spacing + textFieldPlaceable.width,
                titlePlaceable.width * 2 - horizontalMargin,
                constraints.minWidth,
            )
        }
        val height = constraints.constrainHeight(maxOf(titlePlaceable.height, textFieldPlaceable.height))
        layout(width, height) {
            titlePlaceable.placeRelative(0, (height - titlePlaceable.height) / 2)
            textFieldPlaceable.placeRelative(
                width - textFieldPlaceable.width,
                (height - textFieldPlaceable.height) / 2,
            )
        }
    }
}

/**
 * 开关设置行：委托 miuix 官方 `SwitchPreference`（整行可点切换 + 按压反馈 + `Role.Switch` 语义）。
 */
@Composable
fun MiuixSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    SwitchPreference(
        checked = checked,
        onCheckedChange = onCheckedChange,
        title = title,
        modifier = modifier,
        summary = subtitle,
        enabled = enabled,
    )
}

/**
 * 带候选标签的文本设置行：外观与 `TextFieldPreference` 一致，直接放进 `MiuixListSection` 卡片内。
 * 获焦且候选非空时在行下方内联展开横向候选胶囊；选中后先收起焦点再回调 [onSuggestionSelect]。
 */
@Composable
fun MiuixSuggestionRow(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: List<String>,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    onSuggestionSelect: (String) -> Unit = onValueChange,
) {
    val state = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.edit { replace(0, length, value) }
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != currentValue) currentOnValueChange(text)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        TextFieldPreference(
            state = state,
            title = title,
            placeholder = placeholder,
            enabled = enabled,
            interactionSource = interactionSource,
        )
        if (enabled && focused && suggestions.isNotEmpty()) {
            AppChipGroup(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
            ) {
                suggestions.forEach { item ->
                    AppChip(
                        label = item,
                        selected = false,
                        onClick = {
                            focusManager.clearFocus()
                            onSuggestionSelect(item)
                        },
                    )
                }
            }
        }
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

/** 卡片内嵌分段选择行：标题（可选副标题）+ 满宽 Squircle 分段控件，适合 2–3 项切换。 */
@Composable
fun MiuixSegmentedRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) cs.onBackground else cs.onSurfaceVariantSummary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                )
            }
        }
        AppSegmentedControl(
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            items = options,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 常驻搜索框：miuix `InputField`（自带清除按钮）。
 * - `autoFocus = true` 时初始化 `expanded = true`，交由 `InputField` 自动拉起焦点与键盘（如文章页内查找）；
 * - 失焦且内容为空时将 `expanded` 复位为 `false`，确保占位提示文字重新显示（避免 `InputField` 永久隐藏 label）。
 */
@Composable
fun MiuixSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: (String) -> Unit = {},
    color: Color = MiuixTheme.colorScheme.surfaceContainerHigh,
    autoFocus: Boolean = false,
) {
    var expanded by remember { mutableStateOf(autoFocus) }
    var wasFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(focused, query) {
        if (focused) {
            wasFocused = true
        } else if (wasFocused && query.isEmpty()) {
            // 只在「曾经聚焦后失焦且为空」时复位，避免 autoFocus 首次进入就被收起。
            expanded = false
        }
    }

    InputField(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = onSearch,
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
        label = placeholder,
        color = color,
        interactionSource = interactionSource,
    )
}
