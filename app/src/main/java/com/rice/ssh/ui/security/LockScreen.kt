package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import androidx.compose.ui.platform.LocalContext

import androidx.biometric.BiometricPrompt
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.rice.ssh.AppContainer
import com.rice.ssh.data.AppSettings
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Exposes security settings and verifies PIN or pattern credentials against stored hashes. */
class LockViewModel(private val container: AppContainer) : ViewModel() {
    /** Observable security settings. */
    val settings = container.prefs.settings


    /** Returns true when [credential] matches the stored unlock credential hash. */
    fun submit(credential: String, current: AppSettings): Boolean =
        container.crypto.verifyPin(credential, current.pinSalt, current.pinHash)
}

/**
 * Full-screen app lock gate supporting biometric, PIN, and pattern unlock.
 *
 * Biometrics are never prompted automatically: the user taps the biometric button and may
 * choose another method from the system prompt. Credential entry is always in-app without
 * the system keyboard. Correct credentials or successful biometrics unlock immediately;
 * incorrect entries are allowed repeatedly without lockout logic.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LockScreen(onBack: (() -> Unit)? = null, onUnlocked: () -> Unit) {
    val vm = containerViewModel { LockViewModel(it) }
    val settings by vm.settings.collectAsState(initial = null)
    var pin by remember { mutableStateOf("") }
    var pattern by remember { mutableStateOf(emptyList<Int>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var prompting by remember { mutableStateOf(false) }
    var showCredential by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val unlockProgress by animateFloatAsState(
        targetValue = if (unlocking) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "unlockProgress",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (unlocking) 1.18f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "unlockIconScale",
    )
    val biometricAvailable = rememberBiometricAvailability()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun completeUnlock() {
        if (unlocking) return
        unlocking = true
        scope.launch {
            delay(180)
            onUnlocked()
        }
    }

    val prompter = rememberBiometricPrompter(
        onSuccess = {
            prompting = false
            completeUnlock()
        },
        onError = { code, _ ->
            prompting = false
            if (code == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                showCredential = true
                pin = ""
                pattern = emptyList()
                error = null
            }
            biometricErrorMessage(context, code)?.let { error = it }
        },
    )


    LaunchedEffect(Unit) {
        keyboard?.hide()
    }

    val biometricReady = settings?.let {
        it.pinEnabled && it.biometricEnabled && biometricAvailable
    } == true
    val showBiometric = settings?.let { it.biometricEnabled && biometricAvailable && prompter != null } == true
    val isPattern = settings?.lockCredentialType == AppSettings.CREDENTIAL_PATTERN
    val credentialShort = stringResource(if (isPattern) R.string.lock_pattern else R.string.lock_pin)

    Scaffold(
        topBar = { if (onBack != null) RiceTopBar(title = stringResource(R.string.lock_screen_title), onBack = onBack) },
    ) { padding ->
        val s = settings ?: return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .graphicsLayer {
                    alpha = 1f - unlockProgress * 0.92f
                    scaleX = 1f + unlockProgress * 0.06f
                    scaleY = 1f + unlockProgress * 0.06f
                    translationY = -unlockProgress * 28.dp.toPx()
                }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(80.dp),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    shape = CircleShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            if (unlocking) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .size(36.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                    rotationZ = -12f * unlockProgress
                                },
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            if (!s.pinEnabled) {
                Text(stringResource(R.string.lock_disabled), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.lock_disabled_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
                return@Column
            }

            Text(stringResource(R.string.lock_locked_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)

            val credentialView = showCredential || !biometricReady
            if (!credentialView && showBiometric) {

                FilledTonalButton(
                    enabled = !unlocking,
                    onClick = {
                        if (!prompting) {
                            prompting = true
                            if (prompter?.authenticate(context.getString(R.string.lock_biometric_title), context.getString(R.string.lock_biometric_subtitle), context.getString(R.string.lock_other_methods)) != true) prompting = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 26.dp).height(54.dp),
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.lock_use_biometric), style = MaterialTheme.typography.titleMedium)
                }
                TextButton(
                    onClick = {
                        showCredential = true
                        pin = ""
                        pattern = emptyList()
                        error = null
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text(stringResource(R.string.lock_other_methods)) }
                if (error != null) {
                    Text(
                        error!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            } else {
                if (showBiometric) {
                    TextButton(
                        onClick = {
                            showCredential = false
                            pin = ""
                            pattern = emptyList()
                            error = null
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.lock_use_biometric))
                    }
                }
                if (isPattern) {
                    PatternPad(
                        pattern = pattern,
                        onPatternChange = {
                            pattern = it
                            error = null
                        },
                        onPatternComplete = { result ->
                            if (!unlocking) {
                                if (result.size < PATTERN_MIN_LENGTH) {
                                    pattern = emptyList()
                                    error = context.getString(R.string.lock_pattern_min, PATTERN_MIN_LENGTH)
                                } else {
                                    val ok = vm.submit(encodePattern(result), s)
                                    pattern = emptyList()
                                    if (ok) {
                                        completeUnlock()
                                    } else {
                                        error = context.getString(R.string.lock_pattern_wrong)
                                    }
                                }
                            }
                        },
                        enabled = !unlocking,
                        isError = error != null,
                        modifier = Modifier.fillMaxWidth().widthIn(max = 300.dp).padding(top = 12.dp),
                    )
                } else {
                    val knownLength = s.lockCredentialLength
                    PinDots(pin.length, modifier = Modifier.padding(top = 16.dp))
                    PinKeypad(
                        value = pin,
                        onValueChange = { input ->
                            if (!unlocking) {
                                val next = input.filter { c -> c.isDigit() }.take(PIN_MAX_LENGTH)
                                pin = next
                                error = null
                                val expected = knownLength.takeIf { it in PIN_MIN_LENGTH..PIN_MAX_LENGTH }
                                val shouldVerify = if (expected != null) next.length == expected else next.length >= PIN_MIN_LENGTH
                                if (shouldVerify) {
                                    if (vm.submit(next, s)) {
                                        pin = ""
                                        completeUnlock()
                                    } else if (expected != null || next.length == PIN_MAX_LENGTH) {
                                        pin = ""
                                        error = context.getString(R.string.lock_pin_wrong)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = !unlocking,
                    )
                }
                when {
                    error != null -> Text(
                        error!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    s.biometricEnabled && !biometricAvailable -> Text(
                        stringResource(R.string.lock_biometric_unavailable_use, credentialShort),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
            if (onBack != null) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(48.dp),
                ) { Text(stringResource(R.string.common_back)) }
            }
        }
    }
}
