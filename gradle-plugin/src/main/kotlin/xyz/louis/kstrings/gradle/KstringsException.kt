package xyz.louis.kstrings.gradle

import org.gradle.api.GradleException

/**
 * A user-facing error in the strings YAML, or an invalid plugin configuration.
 */
internal class KstringsException(message: String) : GradleException(message)
