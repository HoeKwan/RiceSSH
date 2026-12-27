package com.rice.ssh.ui.terminal

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.rice.ssh.data.AppPrefs
import com.rice.ssh.data.AppSettings
import com.rice.ssh.terminal.TerminalCursorStyle
import com.rice.ssh.terminal.TerminalEmulator
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.terminal.TerminalView
import com.rice.ssh.ui.common.isAppInDarkTheme
import kotlinx.coroutines.launch

/**
 * Reusable appearance control panel shared by settings and the full-screen preview.
 *
 * Persists theme, font, font size, margin, cursor style, blink, remote cursor locking, and
 * text-size gesture toggles immediately through [prefs]. Font and margin adjustments clamp
 * to supported ranges; [onFontSizeApplied] lets the preview reset temporary zoom overrides.
 */
@Composable
fun TerminalAppearanceControls(
    settings: AppSettings?,
    prefs: AppPrefs,
    modifier: Modifier = Modifier,
    onFontSizeApplied: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val themeId = settings?.terminalTheme ?: TerminalTheme.DEFAULT_ID
    val font = settings?.terminalFont ?: ""
    val fontSize = settings?.terminalFontSize ?: 8
    val margin = settings?.terminalMargin ?: 0
    val cursorStyle = settings?.cursorStyle ?: TerminalCursorStyle.BLOCK
    val cursorBlink = settings?.cursorBlink ?: true
    val lockCursorStyle = settings?.lockCursorStyle ?: false
    val volumeKeyFontSize = settings?.volumeKeyFontSize ?: true
    val pinchZoomFontSize = settings?.pinchZoomFontSize ?: false

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.appearance_theme), style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(TerminalTheme.THEMES, key = { it.id }) { theme ->
                ThemeSwatch(
                    theme = theme,
                    selected = theme.id == themeId,
                    onClick = { scope.launch { prefs.setTerminalTheme(theme.id) } },
                )
            }
        }

        Text(stringResource(R.string.appearance_font), style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = font.isEmpty(),
                onClick = { scope.launch { prefs.setTerminalFont("") } },
                label = { Text(stringResource(R.string.appearance_system_default)) },
            )
            TerminalTheme.FONT_FILES.forEach { (label, path) ->
                FilterChip(
                    selected = font == path,
                    onClick = { scope.launch { prefs.setTerminalFont(path) } },
                    label = { Text(label) },
                )
            }
        }

        StepperRow(
            title = stringResource(R.string.appearance_font_size),
            valueText = "$fontSize pt",
            canDecrease = fontSize > 4,
            canIncrease = fontSize < 20,
            onDecrease = {
                onFontSizeApplied()
                scope.launch { prefs.setTerminalFontSize((fontSize - 1).coerceAtLeast(4)) }
            },
            onIncrease = {
                onFontSizeApplied()
                scope.launch { prefs.setTerminalFontSize((fontSize + 1).coerceAtMost(20)) }
            },
        )
        StepperRow(
            title = stringResource(R.string.appearance_margin),
            valueText = "$margin",
            canDecrease = margin > 0,
            canIncrease = margin < 8,
            onDecrease = { scope.launch { prefs.setTerminalMargin((margin - 1).coerceAtLeast(0)) } },
            onIncrease = { scope.launch { prefs.setTerminalMargin((margin + 1).coerceAtMost(8)) } },
        )

        Text(stringResource(R.string.appearance_cursor_style), style = MaterialTheme.typography.titleSmall)
        val cursorStyles = listOf(
            TerminalCursorStyle.BLOCK to stringResource(R.string.appearance_cursor_block),
            TerminalCursorStyle.UNDERLINE to stringResource(R.string.appearance_cursor_underline),
            TerminalCursorStyle.BAR to stringResource(R.string.appearance_cursor_bar),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            cursorStyles.forEachIndexed { index, (style, label) ->
                SegmentedButton(
                    selected = cursorStyle == style,
                    onClick = { scope.launch { prefs.setCursorStyle(style) } },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = cursorStyles.size),
                ) {
                    Text(label, maxLines = 1)
                }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                AppearanceSwitchRow(
                    title = stringResource(R.string.appearance_cursor_blink),
                    subtitle = stringResource(R.string.appearance_cursor_blink_desc),
                    checked = cursorBlink,
                    onCheckedChange = { checked -> scope.launch { prefs.setCursorBlink(checked) } },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
                AppearanceSwitchRow(
                    title = stringResource(R.string.appearance_lock_cursor),
                    subtitle = stringResource(R.string.appearance_lock_cursor_desc),
                    checked = lockCursorStyle,
                    onCheckedChange = { checked -> scope.launch { prefs.setLockCursorStyle(checked) } },
                )
            }
        }

        Text(stringResource(R.string.appearance_text_size), style = MaterialTheme.typography.titleSmall)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                AppearanceSwitchRow(
                    title = stringResource(R.string.appearance_volume_keys),
                    subtitle = stringResource(R.string.appearance_volume_keys_desc),
                    checked = volumeKeyFontSize,
                    onCheckedChange = { checked -> scope.launch { prefs.setVolumeKeyFontSize(checked) } },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
                AppearanceSwitchRow(
                    title = stringResource(R.string.appearance_gesture),
                    subtitle = stringResource(R.string.appearance_gesture_desc),
                    checked = pinchZoomFontSize,
                    onCheckedChange = { checked -> scope.launch { prefs.setPinchZoomFontSize(checked) } },
                )
            }
        }
    }
}

@Composable
/** Accessible switch row with title and explanatory subtitle. */
private fun AppearanceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
/** Selectable theme preview card; adaptive themes show a split light and dark sample. */
private fun ThemeSwatch(theme: TerminalTheme, selected: Boolean, onClick: () -> Unit) {
    val light = theme.lightPalette
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = Color(theme.background),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.width(112.dp).height(92.dp),
    ) {
        if (light != null) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    SwatchTerminalPane(
                        foreground = theme.foreground,
                        background = theme.background,
                        cursor = theme.cursor,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    )
                    SwatchTerminalPane(
                        foreground = light.foreground,
                        background = light.background,
                        cursor = light.cursor,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    )
                }
                Text(
                    theme.name,
                    color = Color(theme.foreground),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 10.dp)) {
                Text(
                    "$ whoami",
                    color = Color(theme.foreground),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "~/rice >",
                    color = Color(theme.cursor),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    theme.name,
                    color = Color(theme.foreground),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
/** Miniature terminal rendering used inside a theme swatch. */
private fun SwatchTerminalPane(
    foreground: Int,
    background: Int,
    cursor: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.background(Color(background)).padding(horizontal = 5.dp, vertical = 6.dp),
    ) {
        Text(
            "$ whoami",
            color = Color(foreground),
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "~/rice >",
            color = Color(cursor),
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
            maxLines = 1,
        )
    }
}

@Composable
/** Decrement/value/increment control row for numeric appearance settings. */
private fun StepperRow(
    title: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onDecrease, enabled = canDecrease) {
                Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.appearance_decrease, title))
            }
            Text(
                valueText,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(64.dp),
            )
            IconButton(onClick = onIncrease, enabled = canIncrease) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.appearance_increase, title))
            }
        }
    }
}

/** Synthetic shell transcript rendered by the live appearance preview. */
private val DEMO_SCRIPT = buildString {
    append("\u001b[1;32mrice\u001b[0m@\u001b[1;36mdevbox\u001b[0m:\u001b[1;34m~\u001b[0m$ git status\r\n")
    append("\u001b[1mOn branch main\u001b[0m\r\n")
    append("Your branch is up to date.\r\n\r\n")
    append("\u001b[32m+\u001b[0m RiceSSH UI       \u001b[32mready\u001b[0m\r\n")
    append("\u001b[32m+\u001b[0m Material 3 UI    \u001b[32mapplied\u001b[0m\r\n")
    append("\u001b[33m*\u001b[0m Terminal preview \u001b[33mlive\u001b[0m\r\n\r\n")
    append("\u001b[1;32mrice\u001b[0m@\u001b[1;36mdevbox\u001b[0m:\u001b[1;34m~\u001b[0m$ ")
}

/**
 * Non-interactive terminal preview rendered with the current appearance settings.
 *
 * Feeds [DEMO_SCRIPT] into an emulator on first composition and reapplies font, theme, and
 * cursor settings whenever they change. Used behind the appearance sheet and in settings.
 */
@Composable
fun DemoTerminalView(settings: AppSettings?, modifier: Modifier = Modifier) {
    val appDark = isAppInDarkTheme(settings?.darkTheme ?: 0)
    val emulator = remember {
        TerminalEmulator(80, 24).apply { write(DEMO_SCRIPT) }
    }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TerminalView(ctx).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    this.emulator = emulator
                    applyDemoAppearance(this, settings, appDark)
                }
            },
            update = { tv ->
                tv.emulator = emulator
                applyDemoAppearance(tv, settings, appDark)
            },
        )

        Box(
            Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        )
    }
}

/** Applies resolved appearance settings to the demo terminal view. */
private fun applyDemoAppearance(tv: TerminalView, settings: AppSettings?, appDark: Boolean) {
    tv.terminalType = settings?.emulatorType ?: "linux"
    tv.disableSecureKeyboard = settings?.disableSecureKeyboard ?: false
    tv.demoMode = true
    val density = tv.resources.displayMetrics.density
    tv.applySettings(
        fontPath = settings?.terminalFont ?: "",
        fontSizeSp = settings?.terminalFontSize ?: 8,
        marginPx = ((settings?.terminalMargin ?: 0) * density).toInt(),
        newTheme = TerminalTheme.byId(settings?.terminalTheme ?: TerminalTheme.DEFAULT_ID).resolve(appDark),
        cursorStyle = settings?.cursorStyle ?: TerminalCursorStyle.BLOCK,
        cursorBlink = settings?.cursorBlink ?: true,
        lockCursorStyle = settings?.lockCursorStyle ?: false,
    )
}
