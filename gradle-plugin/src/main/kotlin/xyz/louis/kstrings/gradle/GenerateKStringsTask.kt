package xyz.louis.kstrings.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import xyz.louis.kstrings.gradle.generator.StringsCodeGenerator
import xyz.louis.kstrings.gradle.parser.StringsYamlParser

/**
 * Generates the Kotlin string bundle for one module from its YAML files.
 */
@CacheableTask
abstract class GenerateKStringsTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val yamlFiles: ConfigurableFileCollection

    @get:Input
    @get:Optional
    abstract val packageName: Property<String>

    @get:Input
    abstract val defaultLocales: ListProperty<String>

    @get:Input
    abstract val defaultLocale: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val packageName = packageName.orNull?.takeIf { it.isNotBlank() }
            ?: throw KstringsException("kstrings: set kstrings.packageName for ${project.path}")

        val model = StringsYamlParser(
            fallbackLocales = defaultLocales.get(),
            fallbackDefaultLocale = defaultLocale.get(),
        ).parse(yamlFiles.files)

        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        StringsCodeGenerator().generate(model, packageName, output)
    }
}
