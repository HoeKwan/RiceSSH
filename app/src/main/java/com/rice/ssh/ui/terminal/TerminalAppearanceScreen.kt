package com.rice.ssh.ui.terminal

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.rice.ssh.RiceApp
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.ui.common.isAppInDarkTheme

/**
 * Full-screen terminal appearance preview with a fixed bottom control sheet.
 *
 * The upper area renders [DemoTerminalView] using the selected terminal theme, while the
 * bottom sheet occupies two-thirds of the height, is always open, has no title row, and
 * contains every appearance setting plus a Done button at the bottom. System bar icon
 * contrast follows the previewed theme and is restored when leaving.
 */
@Composable
fun TerminalAppearanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as RiceApp).container
    val settings by container.prefs.settings.collectAsState(initial = null)
    val appDark = isAppInDarkTheme(settings?.darkTheme ?: 0)
    val theme = TerminalTheme.byId(settings?.terminalTheme ?: TerminalTheme.DEFAULT_ID).resolve(appDark)



    val view = LocalView.current
    val window = (context as? Activity)?.window
    DisposableEffect(theme.isDark) {
        if (window != null) WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !theme.isDark
        onDispose {
            if (window != null) WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !appDark
        }
    }

    Box(Modifier.fillMaxSize().background(Color(theme.background))) {
        DemoTerminalView(
            settings = settings,
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.66f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 10.dp,
        ) {
            Column(
                Modifier.fillMaxSize().navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 18.dp, bottom = 14.dp),
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                ) {
                    TerminalAppearanceControls(
                        settings = settings,
                        prefs = container.prefs,
                    )
                }
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.common_done)) }
            }
        }
    }
}
