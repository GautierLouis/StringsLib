package xyz.louis.kstrings.gradle.model

/**
 * Everything needed to generate one module's string bundle.
 */
internal data class StringsModel(
    val locales: List<String>,
    val defaultLocale: String,
    val keys: List<StringKey>,
)

internal data class StringKey(
    val name: String,
    val arguments: List<KeyArgument>,
    val values: Map<String, LocalizedValue>,
    val rich: Boolean,
)

internal data class KeyArgument(val name: String, val type: ArgumentType)

internal enum class ArgumentType(val kotlinType: String) {
    STRING("String"),
    BOOLEAN("Boolean"),
    INT("Int"),
    STYLE_COLOR("StyleColor"),
    STYLE_SIZE("StyleSize"),
    UNIT("() -> Unit"),
}

internal sealed interface LocalizedValue {
    data class Plain(val template: TextTemplate) : LocalizedValue
    data class Rich(val nodes: List<RichNode>) : LocalizedValue
    data class Plural(val forms: Map<String, TextTemplate>) : LocalizedValue
}

internal sealed interface RichNode {
    data class Text(val template: TextTemplate) : RichNode
    data class Styled(val text: TextTemplate, val style: RichStyle) : RichNode
    data class Container(
        val style: RichStyle,
        val paragraph: RichParagraph?,
        val children: List<RichNode>,
    ) : RichNode
}

internal data class RichStyle(
    val bold: StyleValue<Boolean>? = null,
    val italic: StyleValue<Boolean>? = null,
    val underline: StyleValue<Boolean>? = null,
    val strike: StyleValue<Boolean>? = null,
    val weight: StyleValue<Int>? = null,
    val color: StyleValue<ColorValue>? = null,
    val background: StyleValue<ColorValue>? = null,
    val size: StyleValue<SizeValue>? = null,
    val tracking: StyleValue<SizeValue>? = null,
    val sup: StyleValue<Boolean>? = null,
    val sub: StyleValue<Boolean>? = null,
    val font: FontValue? = null,
    val link: RichLink? = null,
)

internal data class RichParagraph(
    val align: StyleValue<AlignValue>? = null,
    val lineHeight: StyleValue<SizeValue>? = null,
    val indent: StyleValue<SizeValue>? = null,
)

internal sealed interface StyleValue<out T> {
    data class Literal<T>(val value: T) : StyleValue<T>
    data class Argument<T>(val name: String) : StyleValue<T>
}

internal data class ColorValue(val argb: Long)

internal data class SizeValue(val value: Float, val unit: SizeUnit)

internal enum class SizeUnit { SP, EM }

internal enum class FontValue { MONO, SERIF, SANS, CURSIVE }

internal enum class AlignValue { START, END, CENTER, JUSTIFY }

internal sealed interface RichLink {
    data class Url(val url: String) : RichLink
    data class UrlArg(val name: String) : RichLink
    data class Click(val handler: String) : RichLink
}

internal data class TextTemplate(val segments: List<TextSegment>)

internal sealed interface TextSegment {
    data class Literal(val text: String) : TextSegment
    data class Argument(val name: String) : TextSegment
}
