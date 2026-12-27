package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

/** Minimum number of distinct nodes in a valid pattern. */
const val PATTERN_MIN_LENGTH = 4
/** Minimum accepted PIN length. */
const val PIN_MIN_LENGTH = 4
/** Maximum accepted PIN length. */
const val PIN_MAX_LENGTH = 12

@Composable
/** Displays PIN progress dots, or an entry hint while [count] is zero. */
fun PinDots(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(44.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (count == 0) {
            Text(
                stringResource(R.string.lock_pin_entry_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(
                text = "●".repeat(count),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                letterSpacing = 5.sp,
                maxLines = 1,
            )
        }
    }
}

/** Digit and action keys arranged in a three-column numeric keypad. */
private val PinKeyRows = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("clear", "0", "back"),
)

/**
 * In-app numeric keypad that appends digits without invoking the system keyboard.
 *
 * @param value Current PIN text.
 * @param onValueChange Called with the updated PIN after digit, clear, or backspace presses.
 * @param maxLength Maximum accepted digit count.
 * @param enabled Disables all keys when false.
 */
@Composable
fun PinKeypad(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLength: Int = PIN_MAX_LENGTH,
    enabled: Boolean = true,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PinKeyRows.forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { key ->
                    Box(
                        Modifier.weight(1f).height(56.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (key) {
                            "clear" -> TextButton(
                                onClick = { onValueChange("") },
                                enabled = enabled && value.isNotEmpty(),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text(stringResource(R.string.common_clear), style = MaterialTheme.typography.titleSmall)
                            }
                            "back" -> TextButton(
                                onClick = { if (value.isNotEmpty()) onValueChange(value.dropLast(1)) },
                                enabled = enabled && value.isNotEmpty(),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = stringResource(R.string.common_delete), modifier = Modifier.height(24.dp))
                            }
                            else -> FilledTonalButton(
                                onClick = {
                                    if (value.length < maxLength) onValueChange(value + key)
                                },
                                enabled = enabled && value.length < maxLength,
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text(
                                    key,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * In-app 3x3 unlock pattern pad with drag tracking and automatic completion on release.
 *
 * Draws nodes and connecting segments on a canvas, selects crossed nodes while dragging,
 * reports the growing pattern through [onPatternChange], and calls [onPatternComplete] when
 * the gesture ends with at least [PATTERN_MIN_LENGTH] nodes. Invalid or short attempts are
 * reported through [isError] styling controlled by the caller.
 */
@Composable
fun PatternPad(
    pattern: List<Int>,
    onPatternChange: (List<Int>) -> Unit,
    onPatternComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
) {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnChange by rememberUpdatedState(onPatternChange)
    val latestOnComplete by rememberUpdatedState(onPatternComplete)
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var pointerOffset by remember { mutableStateOf<Offset?>(null) }

    val activeColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.onSurfaceVariant
    val idleBg = MaterialTheme.colorScheme.surfaceContainerHighest

    fun pointFor(index: Int, size: IntSize): Offset {
        val fractions = floatArrayOf(0.22f, 0.5f, 0.78f)
        val col = index % 3
        val row = index / 3
        return Offset(size.width * fractions[col], size.height * fractions[row])
    }

    fun hitTest(position: Offset, size: IntSize): Int? {
        if (size.width <= 0 || size.height <= 0) return null
        val radius = min(size.width, size.height) * 0.17f
        var best: Int? = null
        var bestDistance = Float.MAX_VALUE
        for (i in 0..8) {
            val distance = (position - pointFor(i, size)).getDistance()
            if (distance <= radius && distance < bestDistance) {
                best = i
                bestDistance = distance
            }
        }
        return best
    }

    Box(
        modifier
            .aspectRatio(1f)
            .onSizeChanged { padSize = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestEnabled) return@awaitEachGesture
                    val size = padSize
                    val working = mutableListOf<Int>()

                    fun track(position: Offset) {
                        pointerOffset = position
                        val hit = hitTest(position, size) ?: return
                        if (hit !in working) {
                            working.add(hit)
                            latestOnChange(working.toList())
                        }
                    }

                    track(down.position)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        track(change.position)
                        change.consume()
                    }
                    pointerOffset = null
                    if (working.isNotEmpty()) latestOnComplete(working.toList())
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val size = IntSize(this.size.width.toInt(), this.size.height.toInt())
            val centers = (0..8).map { pointFor(it, size) }
            val strokeWidth = 8.dp.toPx()

            for (i in 0 until pattern.size - 1) {
                drawLine(
                    color = activeColor,
                    start = centers[pattern[i]],
                    end = centers[pattern[i + 1]],
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            val lastIndex = pattern.lastOrNull()
            val pointer = pointerOffset
            if (enabled && lastIndex != null && pointer != null) {
                drawLine(
                    color = activeColor.copy(alpha = 0.65f),
                    start = centers[lastIndex],
                    end = pointer,
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            centers.forEachIndexed { index, center ->
                if (index in pattern) {
                    drawCircle(color = activeColor.copy(alpha = 0.18f), radius = 24.dp.toPx(), center = center)
                    drawCircle(color = activeColor, radius = 9.dp.toPx(), center = center)
                } else {
                    drawCircle(color = idleBg, radius = 20.dp.toPx(), center = center)
                    drawCircle(color = idleColor.copy(alpha = 0.8f), radius = 5.dp.toPx(), center = center)
                }
            }
        }
    }
}

/** Serializes a pattern node list as comma-separated indices for hashing and verification. */
fun encodePattern(pattern: List<Int>): String = pattern.joinToString(",")
