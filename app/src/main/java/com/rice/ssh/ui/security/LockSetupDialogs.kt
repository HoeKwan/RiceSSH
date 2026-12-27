package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import androidx.compose.ui.platform.LocalContext

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rice.ssh.data.AppSettings

@Composable
/** Full-width safe-area dialog shell with a scrollable rounded surface and cancel header. */
private fun LockDialogShell(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                    }
                    content()
                }
            }
        }
    }
}

@Composable
/** Selectable card for choosing PIN or pattern as the unlock method. */
private fun LockMethodOption(
    title: String,
    onClick: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}

/**
 * Multi-step dialog for setting a new PIN or pattern.
 *
 * Step 0 chooses the method, step 1 collects the first entry, and step 2 asks for confirmation.
 * Mismatches clear the entries and show an error without dismissing the dialog. Completion
 * returns the credential type and verified credential to [onComplete].
 */
@Composable
fun LockSetupDialog(
    onDismiss: () -> Unit,
    onComplete: (type: String, credential: String) -> Unit,
) {
    val context = LocalContext.current
    var type by remember { mutableStateOf(AppSettings.CREDENTIAL_PIN) }
    var step by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var pattern by remember { mutableStateOf(emptyList<Int>()) }
    var error by remember { mutableStateOf<String?>(null) }
    val isPattern = type == AppSettings.CREDENTIAL_PATTERN
    val methodName = if (isPattern) stringResource(R.string.lock_pattern) else stringResource(R.string.lock_pin)

    fun finishInput(credential: String) {
        if (step == 1) {
            first = credential
            pin = ""
            pattern = emptyList()
            error = null
            step = 2
            return
        }
        if (credential == first) {
            onComplete(type, credential)
        } else {
            error = context.getString(if (isPattern) R.string.lock_pattern_mismatch else R.string.lock_pin_mismatch)
            pin = ""
            pattern = emptyList()
        }
    }

    LockDialogShell(
        title = when (step) {
            0 -> stringResource(R.string.lock_setup_title)
            1 -> stringResource(if (isPattern) R.string.lock_draw_pattern else R.string.lock_set_pin)
            else -> stringResource(if (isPattern) R.string.lock_confirm_pattern else R.string.lock_confirm_pin)
        },
        onDismiss = onDismiss,
    ) {
        if (step == 0) {
            LockMethodOption(title = stringResource(R.string.lock_pin)) {
                type = AppSettings.CREDENTIAL_PIN
                step = 1
                error = null
            }
            LockMethodOption(title = stringResource(R.string.lock_pattern)) {
                type = AppSettings.CREDENTIAL_PATTERN
                step = 1
                error = null
            }
        } else {
            if (isPattern) {
                PatternPad(
                    pattern = pattern,
                    onPatternChange = {
                        pattern = it
                        error = null
                    },
                    onPatternComplete = { result ->
                        if (result.size < PATTERN_MIN_LENGTH) {
                            pattern = emptyList()
                            error = context.getString(R.string.lock_pattern_min_setup, PATTERN_MIN_LENGTH)
                        } else {
                            val encoded = encodePattern(result)
                            pattern = emptyList()
                            finishInput(encoded)
                        }
                    },
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth().widthIn(max = 270.dp),
                )
            } else {
                PinDots(pin.length, modifier = Modifier.padding(top = 4.dp))
                PinKeypad(
                    value = pin,
                    onValueChange = {
                        pin = it.filter { c -> c.isDigit() }.take(PIN_MAX_LENGTH)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (error != null) {
                Text(
                    error!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            if (!isPattern) {
                Button(
                    onClick = {
                        if (pin.length < PIN_MIN_LENGTH) {
                            error = context.getString(R.string.lock_pin_min, PIN_MIN_LENGTH)
                        } else {
                            val credential = pin
                            pin = ""
                            finishInput(credential)
                        }
                    },
                    enabled = pin.length >= PIN_MIN_LENGTH,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text(stringResource(if (step == 1) R.string.common_next else R.string.common_done)) }
            }
        }
    }
}
