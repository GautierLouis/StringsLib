package xyz.louis.kstrings.gradle

import java.io.File

/**
 * The starter YAML file created for a module that applies the plugin.
 */
internal object StarterStringsFile {

    const val DIRECTORY = "src/resources/strings"
    const val FILE_NAME = "strings.yml"

    fun render(locales: List<String>, defaultLocale: String): String = buildString {
        append("locales: [")
        append(locales.joinToString(", "))
        append("]\n")
        append("default: ")
        append(defaultLocale)
        append("\n\n")
        append("strings:\n")
    }

    fun isYaml(file: File): Boolean =
        file.isFile && file.extension.lowercase() in YAML_EXTENSIONS

    private val YAML_EXTENSIONS = setOf("yml", "yaml")
}
