package com.rice.ssh.ui.settings

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.rice.ssh.RiceApp
import com.rice.ssh.terminal.KeyBarKey
import com.rice.ssh.terminal.KeyBarKeys
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.terminal.KeyBarColors
import com.rice.ssh.ui.terminal.KeyBarIconFace
import com.rice.ssh.ui.terminal.KeyBarKeyFace
import com.rice.ssh.ui.terminal.KeyBarStyle
import com.rice.ssh.ui.terminal.keyBarColorsFor
import com.rice.ssh.ui.common.isAppInDarkTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Drag payload describing a key being moved from an optional source row and index.
 *
 * A null source row means the key is dragged from the palette; a non-null row represents a
 * reorder or move from an existing key-bar slot.
 */
private data class KeyDragPayload(
    val key: KeyBarKey,

    val fromRow: Int?,
    val fromIndex: Int?,
)

/**
 * Editor for customising the two terminal extra-key rows.
 *
 * Displays a live preview using the active terminal theme colours, two draggable rows of
 * up to [KeyBarKeys.MAX_KEYS_PER_ROW] keys each, and a palette of available keys. Long-press
 * drag reorders or moves keys between rows, removes keys dropped outside the editor, and
 * adds palette keys; changes are persisted immediately with haptic feedback.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KeyBarSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val container = (context.applicationContext as RiceApp).container
    val settings by container.prefs.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val row1 = remember(settings?.keyBarRow1) {
        KeyBarKeys.parse(settings?.keyBarRow1 ?: KeyBarKeys.DEFAULT_ROW1)
    }
    val row2 = remember(settings?.keyBarRow2) {
        KeyBarKeys.parse(settings?.keyBarRow2 ?: KeyBarKeys.DEFAULT_ROW2)
    }
    val currentRow1 by rememberUpdatedState(row1)
    val currentRow2 by rememberUpdatedState(row2)

    val appDark = isAppInDarkTheme(settings?.darkTheme ?: 0)
    val terminalTheme = remember(settings?.terminalTheme, appDark) {
        TerminalTheme.byId(settings?.terminalTheme ?: TerminalTheme.DEFAULT_ID).resolve(appDark)
    }
    val previewColors = remember(terminalTheme) { keyBarColorsFor(terminalTheme) }
    val paletteColors = KeyBarColors(
        barBackground = MaterialTheme.colorScheme.surface,
        keyBackground = MaterialTheme.colorScheme.surfaceContainerHigh,
        keyPressedBackground = MaterialTheme.colorScheme.primaryContainer,
        keyBorder = MaterialTheme.colorScheme.outline,
        keyText = MaterialTheme.colorScheme.onSurface,
        activeBackground = MaterialTheme.colorScheme.primaryContainer,
        activeBorder = MaterialTheme.colorScheme.primary,
        activeText = MaterialTheme.colorScheme.onPrimaryContainer,
    )

    var payload by remember { mutableStateOf<KeyDragPayload?>(null) }
    var dragRootPos by remember { mutableStateOf(Offset.Zero) }
    var screenOrigin by remember { mutableStateOf(Offset.Zero) }
    var editorBounds by remember { mutableStateOf(Rect.Zero) }
    var targetRow by remember { mutableStateOf<Int?>(null) }
    var targetIndex by remember { mutableStateOf<Int?>(null) }
    val editorScroll = rememberScrollState()

    val keyPitchPx = with(density) { (KeyBarStyle.KeyBoxWidth + KeyBarStyle.KeyGap).toPx() }
    val barPaddingPx = with(density) { KeyBarStyle.BarPadding.toPx() }
    val row1TopPx = barPaddingPx
    val row2TopPx = with(density) {
        (KeyBarStyle.BarPadding + KeyBarStyle.KeyRowHeight + KeyBarStyle.KeyRowGap).toPx()
    }

    fun saveRows(r1: List<KeyBarKey>, r2: List<KeyBarKey>) {
        scope.launch {
            container.prefs.setKeyBarRows(KeyBarKeys.encode(r1), KeyBarKeys.encode(r2))
        }
    }

    fun resetDrag() {
        payload = null
        targetRow = null
        targetIndex = null
    }

    fun updateTarget(rootPos: Offset) {
        val bounds = editorBounds
        if (bounds.width > 0f && bounds.height > 0f && bounds.contains(rootPos)) {
            val localX = rootPos.x - bounds.left + editorScroll.value
            val localY = rootPos.y - bounds.top
            val row = if (localY < bounds.height / 2f) 0 else 1
            val keys = if (row == 0) currentRow1 else currentRow2
            val relX = (localX - barPaddingPx).coerceAtLeast(0f)
            val index = (relX / keyPitchPx).roundToInt().coerceIn(0, keys.size)
            targetRow = row
            targetIndex = index
        } else {
            targetRow = null
            targetIndex = null
        }
    }

    fun startDrag(p: KeyDragPayload, rootPos: Offset) {
        payload = p
        dragRootPos = rootPos
        updateTarget(rootPos)
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    fun dragBy(amount: Offset) {
        if (payload == null) return
        dragRootPos += amount
        updateTarget(dragRootPos)
    }

    fun dropDrag() {
        val p = payload ?: return
        val dropRow = targetRow
        val dropIndex = targetIndex
        val r1 = currentRow1.toMutableList()
        val r2 = currentRow2.toMutableList()
        var changed = false

        if (dropRow != null && dropIndex != null) {
            val dst = if (dropRow == 0) r1 else r2
            if (p.fromRow != null && p.fromIndex != null) {
                val src = if (p.fromRow == 0) r1 else r2
                if (p.fromIndex in src.indices) {
                    src.removeAt(p.fromIndex)
                    var insert = dropIndex
                    if (p.fromRow == dropRow && p.fromIndex < dropIndex) insert -= 1
                    dst.add(insert.coerceIn(0, dst.size), p.key)
                    changed = true
                }
            } else if ((r1 + r2).none { it.id == p.key.id }) {
                if (dst.size < KeyBarKeys.MAX_KEYS_PER_ROW) {
                    dst.add(dropIndex.coerceIn(0, dst.size), p.key)
                    changed = true
                } else {
                    Toast.makeText(
                        context,
                        context.getString(R.string.kb_max_keys, KeyBarKeys.MAX_KEYS_PER_ROW),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        } else if (p.fromRow != null && p.fromIndex != null) {

            val src = if (p.fromRow == 0) r1 else r2
            if (p.fromIndex in src.indices) {
                src.removeAt(p.fromIndex)
                changed = true
            }
        }

        if (changed) saveRows(r1, r2)
        resetDrag()
    }

    Box(
        Modifier.fillMaxSize().onGloballyPositioned {
            screenOrigin = it.boundsInRoot().topLeft
        },
    ) {
        Scaffold(
            topBar = {
                RiceTopBar(
                    title = stringResource(R.string.kb_title),
                    onBack = onBack,
                    actions = {
                        val isDefault = settings != null &&
                            row1 == KeyBarKeys.parse(KeyBarKeys.DEFAULT_ROW1) &&
                            row2 == KeyBarKeys.parse(KeyBarKeys.DEFAULT_ROW2)
                        TextButton(
                            enabled = settings != null && !isDefault,
                            onClick = {
                                saveRows(
                                    KeyBarKeys.parse(KeyBarKeys.DEFAULT_ROW1),
                                    KeyBarKeys.parse(KeyBarKeys.DEFAULT_ROW2),
                                )
                            },
                        ) {
                            Text(stringResource(R.string.kb_reset))
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.kb_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                Text(
                    stringResource(R.string.kb_editor),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )


                Box(
                    Modifier.fillMaxWidth()
                        .onGloballyPositioned { editorBounds = it.boundsInRoot() }
                        .clip(RoundedCornerShape(12.dp))
                        .background(previewColors.barBackground)
                        .border(
                            width = if (payload != null && targetRow != null) 2.dp else 1.dp,
                            color = if (payload != null && targetRow != null) {
                                previewColors.activeBorder
                            } else {
                                previewColors.keyBorder.copy(alpha = 0.45f)
                            },
                            shape = RoundedCornerShape(12.dp),
                        ),
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(KeyBarStyle.TotalHeight)
                            .padding(KeyBarStyle.BarPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().horizontalScroll(editorScroll),
                        ) {
                            listOf(row1, row2).forEachIndexed { rowIdx, keys ->
                                Row(
                                    Modifier.height(KeyBarStyle.KeyRowHeight),
                                    horizontalArrangement = Arrangement.spacedBy(KeyBarStyle.KeyGap),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    keys.forEachIndexed { index, key ->
                                        key(key.id) {
                                            val draggingThis = payload?.let {
                                                it.fromRow == rowIdx && it.fromIndex == index
                                            } == true
                                            DraggableKeyFace(
                                                key = key,
                                                colors = previewColors,
                                                modifier = Modifier.width(KeyBarStyle.KeyBoxWidth)
                                                    .fillMaxHeight()
                                                    .alpha(if (draggingThis) 0.25f else 1f),
                                                pressed = draggingThis,
                                                enabled = true,
                                                onStart = { rootPos ->
                                                    startDrag(KeyDragPayload(key, rowIdx, index), rootPos)
                                                },
                                                onDrag = { amount -> dragBy(amount) },
                                                onEnd = { dropDrag() },
                                                onCancel = { resetDrag() },
                                            )
                                        }
                                    }
                                }
                                if (rowIdx == 0) Spacer(Modifier.height(KeyBarStyle.KeyRowGap))
                            }
                        }
                        Spacer(Modifier.width(2.dp))

                        KeyBarIconFace(
                            icon = Icons.Default.Keyboard,
                            colors = previewColors,
                            modifier = Modifier.width(KeyBarStyle.KeyboardWidth).fillMaxHeight(),
                        )
                    }


                    val activeRow = targetRow
                    val activeIndex = targetIndex
                    if (payload != null && activeRow != null && activeIndex != null) {
                        val xPx = with(density) { KeyBarStyle.BarPadding.toPx() } +
                            activeIndex * keyPitchPx - editorScroll.value -
                            with(density) { KeyBarStyle.KeyGap.toPx() } / 2f
                        val yPx = if (activeRow == 0) row1TopPx else row2TopPx
                        Box(
                            Modifier.offset {
                                IntOffset(
                                    xPx.roundToInt().coerceAtLeast(0),
                                    yPx.roundToInt(),
                                )
                            }
                                .width(3.dp).height(KeyBarStyle.KeyRowHeight)
                                .background(previewColors.activeBorder),
                        )
                    }
                }

                Text(
                    stringResource(R.string.kb_palette),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp).padding(top = 4.dp),
                )

                RiceCard {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val usedIds = (row1 + row2).map { it.id }.toSet()
                        KeyBarKeys.ALL.forEach { key ->
                            val used = key.id in usedIds
                            key(key.id) {
                                DraggableKeyFace(
                                    key = key,
                                    colors = paletteColors,
                                    modifier = Modifier
                                        .width(KeyBarStyle.KeyBoxWidth)
                                        .height(KeyBarStyle.KeyRowHeight)
                                        .alpha(if (used) 0.32f else 1f),
                                    pressed = payload?.fromRow == null && payload?.key?.id == key.id,
                                    enabled = !used,
                                    onStart = { rootPos ->
                                        startDrag(KeyDragPayload(key, null, null), rootPos)
                                    },
                                    onDrag = { amount -> dragBy(amount) },
                                    onEnd = { dropDrag() },
                                    onCancel = { resetDrag() },
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }


        val activePayload = payload
        if (activePayload != null) {
            val ghostWidth = with(density) { KeyBarStyle.KeyBoxWidth.toPx() }
            val ghostHeight = with(density) { KeyBarStyle.KeyRowHeight.toPx() }
            val position = dragRootPos - screenOrigin
            Box(
                Modifier.offset {
                    IntOffset(
                        (position.x - ghostWidth / 2f).roundToInt(),
                        (position.y - ghostHeight / 2f).roundToInt(),
                    )
                }
                    .width(KeyBarStyle.KeyBoxWidth).height(KeyBarStyle.KeyRowHeight)
                    .graphicsLayer {
                        scaleX = 1.08f
                        scaleY = 1.08f
                        alpha = 0.96f
                    },
            ) {
                KeyBarKeyFace(
                    label = activePayload.key.label,
                    colors = paletteColors,
                    modifier = Modifier.fillMaxSize(),
                    pressed = true,
                )
            }
        }
    }
}

@Composable
/** Visual key face that reports its root bounds and initiates long-press drag gestures. */
private fun DraggableKeyFace(
    key: KeyBarKey,
    colors: KeyBarColors,
    modifier: Modifier,
    pressed: Boolean,
    enabled: Boolean,
    onStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)

    val gestureModifier = if (enabled) {
        Modifier
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { localOffset -> start(origin + localOffset) },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        drag(dragAmount)
                    },
                    onDragEnd = { end() },
                    onDragCancel = { cancel() },
                )
            }
    } else {
        Modifier
    }

    Box(modifier.then(gestureModifier)) {
        KeyBarKeyFace(
            label = key.label,
            colors = colors,
            modifier = Modifier.fillMaxSize(),
            pressed = pressed,
        )
    }
}
