package com.rice.ssh.ui.terminal

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rice.ssh.terminal.KeyBarKey
import com.rice.ssh.terminal.KeyBarKeyType
import com.rice.ssh.terminal.SpecialKey
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.terminal.TerminalView

/**
 * Resolved colours for extra-key bar surfaces and key caps.
 *
 * @property barBackground Background behind the key rows.
 * @property keyBackground Idle key cap fill.
 * @property keyPressedBackground Key cap fill while pressed.
 * @property keyBorder Idle key outline.
 * @property keyText Idle key label or icon tint.
 * @property activeBackground Fill for latched Ctrl/Alt keys.
 * @property activeBorder Outline for latched keys.
 * @property activeText Label or icon tint for latched keys.
 */
data class KeyBarColors(
    val barBackground: Color,
    val keyBackground: Color,
    val keyPressedBackground: Color,
    val keyBorder: Color,
    val keyText: Color,
    val activeBackground: Color,
    val activeBorder: Color,
    val activeText: Color,
)

/** Derives key-bar colours from a terminal theme by blending foreground, background, and cursor colours. */
fun keyBarColorsFor(theme: TerminalTheme): KeyBarColors {
    val bg = Color(theme.background)
    val fg = Color(theme.foreground)
    val cursor = Color(theme.cursor)
    return KeyBarColors(
        barBackground = bg,
        keyBackground = lerp(bg, fg, 0.07f),
        keyPressedBackground = lerp(bg, fg, 0.20f),
        keyBorder = fg.copy(alpha = 0.34f),
        keyText = fg,
        activeBackground = lerp(bg, cursor, 0.22f),
        activeBorder = cursor.copy(alpha = 0.72f),
        activeText = cursor,
    )
}

/**
 * Shared dimensions and corner shape for the terminal extra-key bar.
 *
 * Annotations that depend on these values require careful inspection before changing them;
 * the bar keeps a fixed two-row height to avoid resizing the terminal during key toggles.
 */
object KeyBarStyle {
    /** Corner radius of each key cap. */
    val KeyCorner = RoundedCornerShape(6.dp)
    /** Height of one key row. */
    val KeyRowHeight = 35.dp
    /** Width of a standard key cap. */
    val KeyBoxWidth = 42.dp
    /** Horizontal gap between adjacent keys. */
    val KeyGap = 2.dp
    /** Vertical gap between the two key rows. */
    val KeyRowGap = 2.dp
    /** Padding around the key rows and keyboard toggle. */
    val BarPadding = 2.dp
    /** Width of the keyboard-toggle column. */
    val KeyboardWidth = 44.dp
    /** Total bar height including both rows and padding. */
    val TotalHeight = 76.dp
}

@Composable
/** Stateless key cap drawing a centered text label with active and pressed colour states. */
fun KeyBarKeyFace(
    label: String,
    colors: KeyBarColors,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    pressed: Boolean = false,
) {
    val bg = when {
        active -> colors.activeBackground
        pressed -> colors.keyPressedBackground
        else -> colors.keyBackground
    }
    val border = if (active) colors.activeBorder else colors.keyBorder
    val textColor = if (active) colors.activeText else colors.keyText
    Box(
        modifier
            .clip(KeyBarStyle.KeyCorner)
            .background(bg)
            .border(1.dp, border, KeyBarStyle.KeyCorner),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
/** Stateless key cap drawing a centered vector icon with active and pressed colour states. */
fun KeyBarIconFace(
    icon: ImageVector,
    colors: KeyBarColors,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    pressed: Boolean = false,
) {
    val bg = when {
        active -> colors.activeBackground
        pressed -> colors.keyPressedBackground
        else -> colors.keyBackground
    }
    val border = if (active) colors.activeBorder else colors.keyBorder
    val tint = if (active) colors.activeText else colors.keyText
    Box(
        modifier
            .clip(KeyBarStyle.KeyCorner)
            .background(bg)
            .border(1.dp, border, KeyBarStyle.KeyCorner),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
/** Pressable key cap with animated scale feedback and no ripple indication. */
private fun KeyBarKeyButton(
    key: KeyBarKey,
    colors: KeyBarColors,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.90f else 1f, label = "keyCapScale")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        KeyBarKeyFace(
            label = key.label,
            colors = colors,
            modifier = Modifier.fillMaxSize(),
            active = active,
            pressed = pressed,
        )
    }
}

@Composable
/** Pressable icon cap used for the keyboard toggle with animated scale feedback. */
private fun KeyBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    colors: KeyBarColors,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "keyboardCapScale")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
    ) {
        KeyBarIconFace(
            icon = icon,
            colors = colors,
            modifier = Modifier.fillMaxSize(),
            active = active,
            pressed = pressed,
        )
    }
}

/**
 * Two-row extra-key bar with an IME toggle for the active terminal.
 *
 * Keys either latch Ctrl/Alt, send literal bytes, or send protocol-aware special keys.
 * Ctrl and Alt latches are read from the attached [TerminalView] and invalidated through
 * [onInvalidate]. The keyboard column shows or hides the soft keyboard according to
 * [imeVisible] and triggers haptic feedback when [hapticEnabled] is true. Rows scroll
 * horizontally once they exceed the available width.
 */
@Composable
fun TerminalKeyBar(
    theme: TerminalTheme,
    imeVisible: Boolean,
    terminalView: () -> TerminalView?,
    latchVersion: Int,
    row1: List<KeyBarKey>,
    row2: List<KeyBarKey>,
    hapticEnabled: Boolean,
    onInvalidate: () -> Unit,
) {
    val tv = terminalView()
    val colors = remember(theme) { keyBarColorsFor(theme) }

    val controlPressed = remember(latchVersion, tv) { tv?.ctrlLatch == true }
    val altPressed = remember(latchVersion, tv) { tv?.altLatch == true }
    val view = LocalView.current

    fun openSoftwareKeyboard() {
        val target = terminalView() ?: return
        if (imeVisible) target.hideSoftKeyboard() else target.showSoftKeyboard()
    }

    fun handleKey(key: KeyBarKey) {
        val target = terminalView() ?: return
        when (key.type) {
            KeyBarKeyType.CTRL -> {
                target.ctrlLatch = !target.ctrlLatch
                onInvalidate()
            }
            KeyBarKeyType.ALT -> {
                target.altLatch = !target.altLatch
                onInvalidate()
            }
            KeyBarKeyType.BYTES -> {
                target.sendText(key.bytes)
                onInvalidate()
            }
            KeyBarKeyType.SPECIAL -> {
                val special: SpecialKey = key.special ?: return
                target.sendSpecialKey(special)
                onInvalidate()
            }
        }
    }

    fun withHaptic(action: () -> Unit): () -> Unit = {
        if (hapticEnabled) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        action()
    }

    fun isActive(key: KeyBarKey): Boolean = when (key.type) {
        KeyBarKeyType.CTRL -> controlPressed
        KeyBarKeyType.ALT -> altPressed
        else -> false
    }

    Row(
        Modifier.fillMaxWidth().height(KeyBarStyle.TotalHeight)
            .background(colors.barBackground).padding(KeyBarStyle.BarPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
        ) {
            KeyBarScrollRow(
                keys = row1,
                colors = colors,
                isActive = ::isActive,
                onKey = { key -> withHaptic { handleKey(key) } },
            )
            Spacer(Modifier.height(KeyBarStyle.KeyRowGap))
            KeyBarScrollRow(
                keys = row2,
                colors = colors,
                isActive = ::isActive,
                onKey = { key -> withHaptic { handleKey(key) } },
            )
        }
        Spacer(Modifier.width(2.dp))
        KeyBarIconButton(
            icon = Icons.Default.Keyboard,
            contentDescription = stringResource(if (imeVisible) R.string.kb_hide_keyboard else R.string.kb_show_keyboard),
            colors = colors,
            active = imeVisible,
            modifier = Modifier.width(KeyBarStyle.KeyboardWidth).fillMaxHeight(),
            onClick = withHaptic { openSoftwareKeyboard() },
        )
    }
}

@Composable
/** Horizontally scrollable row of key caps with spacing and trailing padding. */
private fun KeyBarScrollRow(
    keys: List<KeyBarKey>,
    colors: KeyBarColors,
    isActive: (KeyBarKey) -> Boolean,
    onKey: (KeyBarKey) -> () -> Unit,
) {
    Row(
        Modifier.height(KeyBarStyle.KeyRowHeight),
        horizontalArrangement = Arrangement.spacedBy(KeyBarStyle.KeyGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEach { key ->
            KeyBarKeyButton(
                key = key,
                colors = colors,
                active = isActive(key),
                modifier = Modifier.width(KeyBarStyle.KeyBoxWidth).fillMaxHeight(),
                onClick = onKey(key),
            )
        }
    }
}
