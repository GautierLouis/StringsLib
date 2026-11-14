package xyz.louis.kstrings.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Entry point of the `kstrings` Gradle plugin.
 *
 * The plugin generates `StringsBundle` and `StringsBundles` from the module's YAML string files
 * (`src/resources/strings/`). When the module has no YAML file yet, a starter file is created so
 * the developer has something to edit.
 */
class KstringsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions.create(EXTENSION_NAME, KstringsExtension::class.java)
        val stringsDirectory = project.layout.projectDirectory.dir(StarterStringsFile.DIRECTORY)

        val generateTask = project.tasks.register(GENERATE_TASK_NAME, GenerateKStringsTask::class.java) { task ->
            task.yamlFiles.from(
                project.fileTree(stringsDirectory.asFile) {
                    it.include("**/*.yml")
                    it.include("**/*.yaml")
                },
            )
            task.packageName.set(extension.packageName)
            task.defaultLocales.set(extension.locales)
            task.defaultLocale.set(extension.defaultLocale)
            task.outputDirectory.set(
                project.layout.buildDirectory.dir("generated/kstrings/$COMMON_MAIN/kotlin"),
            )
        }

        project.plugins.withId(KOTLIN_MULTIPLATFORM_PLUGIN_ID) {
            val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
            kotlin.sourceSets.named(COMMON_MAIN).configure { sourceSet ->
                sourceSet.kotlin.srcDir(generateTask.flatMap { it.outputDirectory })
            }
        }

        project.afterEvaluate {
            createStarterFile(project, extension)
        }
    }

    private fun createStarterFile(project: Project, extension: KstringsExtension) {
        val directory = project.layout.projectDirectory.dir(StarterStringsFile.DIRECTORY).asFile
        val existingFiles = directory.listFiles(StarterStringsFile::isYaml).orEmpty()
        if (existingFiles.isNotEmpty()) {
            return
        }

        val file = directory.resolve(StarterStringsFile.FILE_NAME)
        directory.mkdirs()
        file.writeText(
            StarterStringsFile.render(
                locales = extension.locales.get(),
                defaultLocale = extension.defaultLocale.get(),
            ),
        )
        project.logger.lifecycle("kstrings: created ${project.relativePath(file)}")
    }

    companion object {
        const val EXTENSION_NAME = "kstrings"
        const val GENERATE_TASK_NAME = "generateKStrings"
        const val COMMON_MAIN = "commonMain"
        const val KOTLIN_MULTIPLATFORM_PLUGIN_ID = "org.jetbrains.kotlin.multiplatform"
    }
}
