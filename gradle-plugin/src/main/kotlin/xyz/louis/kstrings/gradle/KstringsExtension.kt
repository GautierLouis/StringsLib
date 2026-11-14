package xyz.louis.kstrings.gradle

import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import javax.inject.Inject

/**
 * Configuration of the `kstrings` plugin.
 */
abstract class KstringsExtension @Inject constructor(objects: ObjectFactory) {

    /** Locales written to the starter file and expected for every key. */
    val locales: ListProperty<String> =
        objects.listProperty(String::class.java).convention(DEFAULT_LOCALES)

    /** Locale used when a requested locale is missing. */
    val defaultLocale: Property<String> =
        objects.property(String::class.java).convention(DEFAULT_LOCALE)

    /** Package of the generated `StringsBundle` and `StringsBundles`. */
    val packageName: Property<String> = objects.property(String::class.java)

    companion object {
        val DEFAULT_LOCALES = listOf("en")
        const val DEFAULT_LOCALE = "en"
    }
}
