package xyz.louis.strings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

@Composable
actual fun currentLocaleTag(): String =
    LocalConfiguration.current.locales[0].toLanguageTag()
