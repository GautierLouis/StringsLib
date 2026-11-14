# KStrings: agent instructions

> `kstrings` is a working name. Rename freely, but keep it consistent across modules, the plugin id and the docs.

## 1. Goal

Build a Kotlin Multiplatform library plus a Gradle plugin that turns **YAML string files** into **type-safe, immutable Kotlin code** with **native rich text** support.

The developer writes YAML. The plugin generates, per Gradle module:

1. one **immutable data class** holding every string of the module,
2. **one instance per locale** of that data class,
3. an **accessor object** `Strings` so code reads `Strings.current.hello`, plus `Strings.global.hello` for strings shared app-wide.

No XML anywhere. Strings are validated at build time, and a broken file fails the build with a precise error.

### Non-goals for v1

- Plurals and gender (reserve the syntax, fail with a clear "not supported yet" error, see §4.7).
- Nested key groups (`Strings.login.title`). Keys are flat per module in v1.
- Runtime loading of strings (everything is compiled in).
- Translation tooling or import/export.

---

## 2. Repository layout

```
kstrings/
├── core/            KMP library, no Compose dependency
├── compose/         KMP library, Compose Multiplatform converter and helpers
├── gradle-plugin/   Kotlin/JVM Gradle plugin (parser, validator, KotlinPoet generator)
```

Targets for `core` and `compose`: Android, iOS (arm64, simulatorArm64, x64), JVM desktop. Add wasmJs only if it costs nothing.

Dependencies:
- `gradle-plugin`: SnakeYAML Engine (`org.snakeyaml:snakeyaml-engine`, YAML 1.2), KotlinPoet.
- `compose`: `androidx.compose` / Compose Multiplatform 1.7 or newer (needed for `LinkAnnotation` and `withLink`).
- `core`: Kotlin stdlib and coroutines (for `StateFlow`) only.

---

## 3. What the developer writes

### 3.1 YAML files

Location: `src/resources/strings/*.yml` (or `*.yaml`) in any module that applies the plugin. Several files per module are allowed and are merged. A key defined twice across files is a build error.

```yaml
locales: [en, fr]
default: en
strings:

  # Plain text -> generated as String
  hello:
    en: "Hello"
    fr: "Bonjour"

  # Argument inside text -> generated as a function
  greeting:
    en: "Welcome back, {name}!"
    fr: "Bon retour, {name} !"

  # Rich text: a list. A plain string is literal text.
  # A single-entry map  "text": { style }  styles that text.
  promo:
    en:
      - "Save "
      - "{percent}": { color: "{highlight}", size: 20sp, b: true }
      - " today"
    fr:
      - "Économisez "
      - "{percent}": { color: "{highlight}", size: 20sp, b: true }
      - " aujourd'hui"

  # Links, click handlers, named styles
  terms:
    en:
      - "I accept the "
      - "terms": { link: "https://example.com/terms", u: true }
      - " and the "
      - "privacy policy": { onClick: "{onPrivacy}", style: brand }
    fr:
      - "J'accepte les "
      - "conditions": { link: "https://example.com/terms", u: true }
      - " et la "
      - "politique de confidentialité": { onClick: "{onPrivacy}", style: brand }

  # Nesting: a map with `children` wraps other items in a style
  banner:
    en:
      - b: true
        color: "{accent}"
        children:
          - "New: "
          - "dark mode": { u: true }
    fr:
      - b: true
        color: "{accent}"
        children:
          - "Nouveau : "
          - "mode sombre": { u: true }
```

### 3.2 Gradle configuration

Global module (holds strings reachable from everywhere):

```kotlin
// core-strings/build.gradle.kts
plugins { id("kstrings") }

kstrings {
    packageName   = "com.app.core.strings"
    isGlobal      = true                   // Strings is public, no `global` member
}
```

Feature module (strings bound to this module):

```kotlin
// feature-login/build.gradle.kts
plugins { id("kstrings") }

kstrings {
    packageName   = "com.app.login.strings"
    global(project(":core-strings"), packageName = "com.app.core.strings")
}
```

Notes:
- `global(...)` adds the dependency on the global module to `commonMain` and records its package, so that `Strings.global` can reference it.
- `locales` and `defaultLocale` are expected to match across modules. Recommend a convention plugin or `gradle.properties` to share them. The plugin does **not** cross-check modules. If a module lacks a locale at runtime, resolution falls back (§5.3).
- Optional settings: `visibility` (`INTERNAL` default for non-global modules, `PUBLIC` default for the global module), `missingLocale` (`FAIL` default, or `FALLBACK_TO_DEFAULT`), `composeAnnotations` (default `false`; when `true`, the generated data class is annotated `@androidx.compose.runtime.Immutable`).

---

## 4. YAML specification

### 4.1 Keys

- Key = Kotlin-safe camelCase identifier: `[a-z][A-Za-z0-9]*`.
- Reserved, build error: `global`, `bundle`, `current`, and Kotlin hard keywords.
- Under each key, **every** configured locale must be present (unless `missingLocale = FALLBACK_TO_DEFAULT`, see §6).
- Always quote locale keys that YAML 1.1 would misread (`no`, `on`, `off`). SnakeYAML Engine is YAML 1.2 so `no` is a string, but the docs must still recommend quoting.

### 4.2 A locale value takes one of three shapes

| Shape | Example | Meaning |
|---|---|---|
| Scalar string | `"Hello, {name}"` | Plain text, may contain `{arg}` placeholders |
| List | `- "Save "` … | Rich text (§4.3) |
| Anything else | | Build error |

### 4.3 Rich text list items

Each list item is one of:

1. **Literal text**: a scalar string. `{name}` placeholders are String arguments. Whitespace (including leading and trailing) is preserved exactly.
2. **Styled text (form A)**: a map with **exactly one entry whose value is a map**. The key is the text (placeholders allowed), the value is the style attributes.
   `- "50%": { color: "#E53935", b: true }`
3. **Container**: any other map. It must have a `children` key (a list of items, recursively) and may have style attributes beside it.
   `- { b: true, children: [...] }`

Rule to tell 2 from 3: form A iff the map has one entry and the value is a map. A map without `children` that is not form A is an error ("style without content"). A style item with no text is **never** valid.

### 4.4 Span attributes

Literal values and arguments are both allowed unless noted. An argument is written `"{argName}"` and its Kotlin type comes from the attribute (§4.6).

| Attribute | Value | Compose mapping |
|---|---|---|
| `b`, `i`, `u`, `s` | bool | bold, italic, underline, strikethrough |
| `weight` | 100 to 900 | `fontWeight` |
| `color`, `bg` | `#RRGGBB`, `#AARRGGBB` | `color`, `background` |
| `size`, `tracking` | `20sp`, `1.5em` | `fontSize`, `letterSpacing` |
| `sup`, `sub` | bool | `baselineShift` |
| `font` | `mono`, `serif`, `sans`, `cursive` (literal only) | generic `FontFamily` |
| `style` | name (literal only) | named style from `RichTextStyles` (§5.4) |
| `link` | URL string | `LinkAnnotation.Url` |
| `onClick` | arg only, `"{handler}"` | `LinkAnnotation.Clickable` |
| `inline` | slot id (literal only) | `appendInlineContent(id, text)`; the item text is the alt text |

Not supported in v1 (error if used): `shadow`, `brush`, `localeList`, `textGeometricTransform`, `drawStyle`.

Paragraph attributes go on a container under the key `para`:

```yaml
- para: { align: center, lineHeight: 24sp, indent: 16sp }
  children: [ "…" ]
```

`align`: `start | end | center | justify` (literal only). `lineHeight`, `indent`: size.

### 4.5 Escaping

`{{` and `}}` are literal braces in any string value. A lone `{` or `}` is a build error. YAML gotchas to document and to catch with clear messages:
- an unquoted `{` starts a YAML flow map. Placeholders must be quoted,
- an unquoted `#RRGGBB` is a YAML comment. Colors must be quoted,
- error message example: `core.yml:14:18 key 'promo' [en]: unquoted color value; write color: "#E53935"`.

### 4.6 Arguments and typing

Argument names are `[a-zA-Z_][a-zA-Z0-9_]*`. Kebab-case (`arg-color`) is accepted and converted to camelCase (`argColor`). A collision after conversion is an error.

The Kotlin type is inferred from the **position**:

| Where the placeholder appears | Kotlin type |
|---|---|
| inside text (literal or span text) | `String` |
| `color`, `bg` | `StyleColor` |
| `size`, `tracking`, `lineHeight`, `indent` | `StyleSize` |
| `b`, `i`, `u`, `s`, `sup`, `sub` | `Boolean` |
| `weight` | `Int` |
| `link` | `String` |
| `onClick` | `() -> Unit` |

Rules:
- The same argument name used with two different types in one key is an error.
- Every locale of a key must use the **same set of arguments with the same types** (order of first appearance in the default locale defines the parameter order).
- A key with arguments is generated as a function. A key without is generated as a property.

### 4.6.1 Return type

- Key whose every locale is plain (scalar, or a list with no styled item): `String`.
- Key where **any** locale has a styled item, link, container or paragraph: **all locales** use `RichText`.

---

## 5. Runtime library

### 5.1 `core`: neutral rich text model (no Compose)

```kotlin
sealed interface Node
data class Text(val value: String) : Node
data class Span(val spec: SpanSpec, val children: List<Node>) : Node
data class LinkNode(val target: LinkTarget, val children: List<Node>) : Node
data class InlineSlot(val id: String, val alt: String) : Node
data class ParagraphNode(val spec: ParagraphSpec, val children: List<Node>) : Node

data class SpanSpec(
    val bold: Boolean? = null, val italic: Boolean? = null,
    val underline: Boolean? = null, val strike: Boolean? = null,
    val weight: Int? = null, val color: StyleColor? = null, val background: StyleColor? = null,
    val size: StyleSize? = null, val tracking: StyleSize? = null,
    val sup: Boolean? = null, val sub: Boolean? = null,
    val font: FontKind? = null, val style: String? = null,
)
data class ParagraphSpec(val align: TextAlign? = null, val lineHeight: StyleSize? = null, val indent: StyleSize? = null)

sealed interface LinkTarget {
    data class Url(val url: String) : LinkTarget
    data class Click(val action: () -> Unit) : LinkTarget
}

@JvmInline value class StyleColor(val argb: Long)
data class StyleSize(val value: Float, val unit: SizeUnit)   // SP or EM

data class RichText(val nodes: List<Node>) {
    val plain: String        // concatenated text, no styling, for logs, tests, a11y, non-Compose targets
    override fun toString() = plain
}

fun richText(block: RichTextBuilder.() -> Unit): RichText   // DSL used by generated code
```

The tree is deliberately range-free: arguments change text length at runtime, so ranges are only computed by the renderer.

### 5.2 `core`: locale holder

```kotlin
object StringsLocale {
    val flow: StateFlow<String>   // current BCP-47 tag, initial value = system locale
    var current: String           // getter/setter
    fun set(tag: String)
}
expect fun systemLocaleTag(): String   // Android/JVM: Locale.getDefault().toLanguageTag(); iOS: NSLocale
```

There is exactly one `StringsLocale` per app (it lives in `core`), so a single `set("fr")` switches every module and the global strings.

### 5.3 Locale resolution (used by generated code)

`resolve(tag)`: exact match (case-insensitive, `fr-FR`) → language only (`fr`) → `defaultLocale`.

### 5.4 `compose`

```kotlin
@Composable fun RichText.toAnnotatedString(
    styles: RichTextStyles = LocalRichTextStyles.current,
    inline: Map<String, InlineTextContent> = LocalInlineContent.current,   // used by `inline:`
): AnnotatedString

@Composable fun StringsLocaleHost(content: @Composable () -> Unit)
// collects StringsLocale.flow as state and wraps content in key(tag) { ... }
// so a locale change recomposes the whole subtree; locale switches are rare, simplicity wins.

class RichTextStyles(vararg pairs: Pair<String, SpanStyle>)   // backs `style: brand`
val LocalRichTextStyles: ProvidableCompositionLocal<RichTextStyles>
val LocalInlineContent: ProvidableCompositionLocal<Map<String, InlineTextContent>>
```

Converter mapping: `Span` → `withStyle(SpanStyle)`, `LinkNode.Url` → `withLink(LinkAnnotation.Url)`, `LinkNode.Click` → `withLink(LinkAnnotation.Clickable(...))`, `InlineSlot` → `appendInlineContent`, `ParagraphNode` → `withStyle(ParagraphStyle)`. An unknown `style:` name is ignored and logged in debug.

---

## 6. Generated code

The generator is deterministic: keys and locales keep YAML / Gradle order, and output is stable between runs. Every file starts with `// Generated by kstrings. Do not edit.`

For `feature-login` (package `com.app.login.strings`, locales `en`, `fr`), from the YAML in §3.1:

### 6.1 Data class (immutable)

```kotlin
internal data class StringsBundle(
    val hello: String,
    val greeting: (name: String) -> String,
    val promo: (percent: String, highlight: StyleColor) -> RichText,
    val terms: (onPrivacy: () -> Unit) -> RichText,
    val banner: (accent: StyleColor) -> RichText,
)
```

- Visibility follows the `visibility` setting. Generated instances are singletons, so function-typed properties compare by identity, which is fine. Document this.
- Locale property names: `en`, `fr`, `pt-BR` → `ptBR`.

### 6.2 One instance per locale

```kotlin
internal object StringsBundles {
    val en = StringsBundle(
        hello = "Hello",
        greeting = { name -> "Welcome back, $name!" },
        promo = { percent, highlight -> richText {
            text("Save ")
            span(SpanSpec(color = highlight, size = StyleSize(20f, SizeUnit.SP), bold = true)) { text(percent) }
            text(" today")
        } },
        // …
    )
    val fr = StringsBundle( /* … */ )

    val all: Map<String, StringsBundle> = mapOf("en" to en, "fr" to fr)
    fun resolve(tag: String): StringsBundle   // §5.3, default locale baked in
}
```

String literals in generated code must be escaped correctly (`$`, `"`, `\`, newlines).

### 6.3 Accessor object

Module-bound module (`isGlobal = false`):

```kotlin
internal object Strings {
    /** Strings shared across the whole app. */
    val global: com.app.core.strings.Strings get() = com.app.core.strings.Strings

    val hello: String get() = bundle.hello
    fun greeting(name: String): String = bundle.greeting(name)
    fun promo(percent: String, highlight: StyleColor): RichText = bundle.promo(percent, highlight)
    fun terms(onPrivacy: () -> Unit): RichText = bundle.terms(onPrivacy)

    private val bundle: StringsBundle get() = StringsBundles.resolve(StringsLocale.current)
}
```

Global module (`isGlobal = true`): same shape, **public** by default, and **no** `global` member.

Usage:

```kotlin
Text(Strings.hello)                                  // this module's strings
Text(Strings.global.hello)                           // global strings, any module
Text(Strings.promo("50%", Color.Red.toStyleColor()).toAnnotatedString())
```

Both `Strings` objects have the same simple name in different packages. In generated code always use the fully qualified name for the global one. If a key is named `global`, the build fails (§4.1).

---

## 7. Gradle plugin behaviour

1. Registers a task `generateKStrings` per module: `@CacheableTask`, inputs = the YAML files (`@PathSensitive(RELATIVE)`) plus the extension values, output = a generated directory.
2. Adds that directory to `kotlin.sourceSets.commonMain` and makes **all** compilation tasks depend on it. Also wire `*SourcesJar`, ktlint/detekt/spotless-style tasks if present, to avoid "implicit dependency" errors.
3. Adds the `core` dependency to `commonMain` (`api` in the global module, `implementation` elsewhere) and `compose` only when the Compose plugin is applied.
4. Parses YAML with SnakeYAML Engine **at the node level (`Compose` API, not plain `load`)** to keep start marks, so every error reports `file:line:column`, the key, and the locale.
5. Fails on duplicate YAML keys (the engine does this by default; keep it on).

### Validation checklist (all errors fail the build, message format `file:line:col key 'x' [locale]: reason`)

- Missing locale for a key (or warn, if `missingLocale = FALLBACK_TO_DEFAULT`); locale in YAML that is not configured.
- Invalid key name, reserved key, duplicate key across files.
- Unbalanced or unescaped braces, empty placeholder `{}`.
- Argument set or types differ between locales of a key; same argument used with two types.
- Unknown attribute, malformed color, unit or number, `style`/`font`/`align`/`inline` given an argument.
- Style item with no text; container with no `children`; empty `children`.
- Plural syntax (§4.7).
- Warnings (not errors): a link, inline slot or `onClick` present in one locale and not in another for the same key; keys unused cannot be detected, so skip.

---

## 8. Quality requirements

- **Tests**
  - Parser unit tests, golden YAML → model.
  - Validator tests, one per rule in §7 including exact error text and positions.
  - Generator golden-file tests (generated `.kt` compared to checked-in expected files).
  - Gradle TestKit functional tests for the plugin (build success, build failure with message, up-to-date and cache hits, a change in YAML regenerating).
  - Converter tests: `RichText` → `AnnotatedString` span ranges, with arguments of different lengths.
  - Locale resolution tests (`fr-FR` → `fr`, unknown → default).
- **Sample**: `sample/` builds for Android and desktop at minimum, shows global and module strings, a locale switcher using `StringsLocaleHost`, links, `onClick`, named styles and one inline slot.
- **Docs**: a README covering install, the YAML spec (§4 condensed), the Gradle options, and the "YAML pitfalls" (§4.5).
- Kotlin code style: official, explicit API mode on `core` and `compose`.

---

## 9. Milestones

Complete and commit each before starting the next. Do not start M(n+1) with M(n) tests failing.

1. **M1: core model and Compose converter.** `RichText`, builder DSL, `StringsLocale`, `toAnnotatedString`, tests.
2. **M2: parser and validator.** YAML → internal model with positions, full validation list, tests.
3. **M3: generator.** Model → KotlinPoet: data class, instances, accessor (module-bound only), golden tests.
4. **M4: Gradle plugin and global/module wiring.** Task, source set wiring, `isGlobal`, `global(...)`, TestKit tests.
5. **M5: sample app, docs, polish.** Inline slots, named styles, README.

## 10. Working rules for the agent

- Follow this document. If something is ambiguous or contradictory, **stop and list the question with a proposed default** instead of guessing silently.
- Do not add features outside §1 and §4. Anything marked "not supported yet" stays an error.
- Keep the generated code readable and formatted. Someone will read it in the IDE.
- At the end of each milestone, report: what was done, what was deferred, any deviation from this document and why.
