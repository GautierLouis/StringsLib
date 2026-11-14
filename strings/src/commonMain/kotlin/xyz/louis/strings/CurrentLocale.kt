package xyz.louis.strings

import androidx.compose.runtime.Composable

/**
 * The locale tag used by the generated string accessors.
 *
 * Implementations read the locale from composition, so a configuration/locale change
 * recomposes callers instead of leaving a stale provided bundle:
 * - Android: `LocalConfiguration` (observable).
 * - iOS: the current system locale (iOS applies language changes by relaunching the app).
 */
@Composable
expect fun currentLocaleTag(): String
