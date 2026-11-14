# Strings

A minimal Kotlin Multiplatform library targeting Android and iOS.

Maven coordinates: `xyz.louis.strings:strings:1.0.0`

## Layout

- [/strings](./strings) is the library module. It applies the Kotlin Multiplatform
  and Android-KMP plugins and publishes everything.
- [/gradle-plugin](./gradle-plugin) is the `kstrings` Gradle plugin.
- The root project only declares the plugin versions shared by modules.

## API

```kotlin
package xyz.louis.strings

fun hello(): String // "Hello, World!"
```

## Locale

Generated accessors read `androidx.compose.ui.text.intl.Locale.current` (the same source Compose
Resources uses). `@Preview(locale = "fr")` therefore previews the French values with no
kstrings-specific setup.

## kstrings Gradle plugin

The plugin turns YAML string files into type-safe Kotlin. Supported today: flat keys with plain
text values; placeholders become function parameters, and every declared locale gets an instance.

```kotlin
plugins {
    id("kstrings")
}

kstrings {
    packageName.set("com.example.strings") // required to generate
    locales.set(listOf("en", "fr"))        // starter-file defaults: [en]
    defaultLocale.set("en")                // starter-file default: en
}
```

YAML files live in `src/resources/strings/` (`*.yml` or `*.yaml`):

```yaml
locales: [en, fr]
default: en

strings:
  hello:
    en: "Hello"
    fr: "Bonjour"
  greeting:
    en: "Welcome back, {name}!"
    fr: "Bon retour, {name} !"
```

`./gradlew generateKStrings` (also wired into compilation) generates
`build/generated/kstrings/commonMain/kotlin/.../StringsBundle.kt`. Access mirrors Compose
Resources: keys are `StringsResource` values looked up with `stringResource` (composable) or
`getString` (non-composable):

```kotlin
Text(stringResource(Strings.hello))
Text(stringResource(Strings.greeting, "Lou")) // placeholder → argument

val greeting = getString(Strings.greeting, "Lou") // outside composition
```

The generated file contains an `@Immutable` `StringsBundle` data class (so Compose can treat it as
stable), one private instance per locale named after the tag (`stringsEn`, `stringsFr`, …), a
private tag → instance map, and the key accessors:

```kotlin
@Immutable
internal data class StringsBundle(
  public val hello: String,
  public val greeting: (name: String) -> String,
)

private val stringsEn: StringsBundle = StringsBundle(/* … */)
private val stringsFr: StringsBundle = StringsBundle(/* … */)
private val stringsByTag: Map<String, StringsBundle> = mapOf("en" to stringsEn, "fr" to stringsFr)

private fun resolve(tag: String): StringsBundle = /* exact tag → language → default */

internal object Strings {
  public val hello: StringsResource = StringsResource("hello")
  public val greeting: StringsResource = StringsResource("greeting")
}

@Composable
internal fun stringResource(resource: StringsResource, vararg args: Any): String {
  val tag = Locale.current.toLanguageTag()
  return resolveValue(resolve(tag), resource, args)
}

internal fun getString(resource: StringsResource, vararg args: Any): String {
  val tag = Locale.current.toLanguageTag()
  return resolveValue(resolve(tag), resource, args)
}

private fun resolveValue(bundle: StringsBundle, resource: StringsResource, args: Array<out Any>): String =
  when (resource.key) {
    "hello" -> bundle.hello
    "greeting" -> bundle.greeting(args[0] as String)
    else -> error("Unknown kstrings key: " + resource.key)
  }
```

The YAML `default` is the fallback in `resolve` (unknown or missing locale). The active locale
comes from Compose (`Locale.current`), so `@Preview(locale = "fr")` previews the French values,
and `getString` uses the same source outside composition. `StringsResource` lives in
`xyz.louis.strings`.


Applying the plugin to a module without YAML creates a starter `strings.yml`; existing files are
never overwritten. When the YAML declares `locales`/`default`, those win over the extension values.
Validation errors fail the build with `file:line:column key 'x' [locale]: reason`.

Not supported yet: rich text lists, links, inline slots, plurals and arguments of non-String types.
They fail with an explicit "not supported yet" error.

Publishing to mavenLocal also publishes the plugin and its marker
(`kstrings:kstrings.gradle.plugin:1.0.0`):

```shell
./gradlew publishToMavenLocal
```

## Build and publish locally

```shell
./gradlew build
./gradlew publishToMavenLocal
```

`publishToMavenLocal` writes the library to `~/.m2/repository/xyz/louis/strings/strings/1.0.0/`.

## Consuming it

Add `mavenLocal()` to the consuming project's repositories, then declare the dependency:

```kotlin
commonMain.dependencies {
    implementation("xyz.louis.strings:strings:1.0.0")
}
```

After changing the library, rerun `./gradlew publishToMavenLocal` before rebuilding
the consumer. Bump `version` in [strings/build.gradle.kts](./strings/build.gradle.kts)
when the consumer should pick up the change (recommended), or run the consumer build
with `--refresh-dependencies`, since Gradle caches already-resolved artifacts.
