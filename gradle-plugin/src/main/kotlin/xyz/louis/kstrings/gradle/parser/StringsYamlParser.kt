package xyz.louis.kstrings.gradle.parser

import java.io.File
import java.util.Locale
import xyz.louis.kstrings.gradle.KstringsException
import xyz.louis.kstrings.gradle.model.AlignValue
import xyz.louis.kstrings.gradle.model.ArgumentType
import xyz.louis.kstrings.gradle.model.ColorValue
import xyz.louis.kstrings.gradle.model.FontValue
import xyz.louis.kstrings.gradle.model.KeyArgument
import xyz.louis.kstrings.gradle.model.LocalizedValue
import xyz.louis.kstrings.gradle.model.RichLink
import xyz.louis.kstrings.gradle.model.RichNode
import xyz.louis.kstrings.gradle.model.RichParagraph
import xyz.louis.kstrings.gradle.model.RichStyle
import xyz.louis.kstrings.gradle.model.SizeUnit
import xyz.louis.kstrings.gradle.model.SizeValue
import xyz.louis.kstrings.gradle.model.StringKey
import xyz.louis.kstrings.gradle.model.StringsModel
import xyz.louis.kstrings.gradle.model.StyleValue
import xyz.louis.kstrings.gradle.model.TextSegment
import xyz.louis.kstrings.gradle.model.TextTemplate
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.composer.Composer
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.parser.ParserImpl
import org.snakeyaml.engine.v2.scanner.StreamReader

/**
 * Reads and validates the YAML string files of one module.
 */
internal class StringsYamlParser(
    private val fallbackLocales: List<String>,
    private val fallbackDefaultLocale: String,
) {

    fun parse(files: Collection<File>): StringsModel {
        val parsedFiles = files.filter { it.isFile }.sortedBy { it.name }.map(::parseFile)

        val locales = parsedFiles.declaredValues { it.locales }
            ?.also { declared ->
                if (parsedFiles.mapNotNull { it.locales }.any { it != declared }) {
                    fail("${parsedFiles.first().name}: files declare different locales")
                }
            }
            ?: fallbackLocales
        val defaultLocale = parsedFiles.declaredValues { it.defaultLocale } ?: fallbackDefaultLocale

        if (locales.isEmpty()) {
            fail("at least one locale must be declared")
        }
        locales.forEach { validateLocaleTag(it) }
        validateLocaleTag(defaultLocale)
        if (defaultLocale !in locales) {
            fail("default locale '$defaultLocale' is not declared in locales $locales")
        }

        val keys = LinkedHashMap<String, RawKey>()
        for (file in parsedFiles) {
            for (key in file.keys) {
                val previous = keys.putIfAbsent(key.name, key)
                if (previous != null) {
                    fail("${key.position}: key '${key.name}': already defined at ${previous.position}")
                }
            }
        }

        val modelKeys = keys.values.map { key -> buildKey(key, locales, defaultLocale) }

        return StringsModel(locales = locales, defaultLocale = defaultLocale, keys = modelKeys)
    }

    private fun buildKey(key: RawKey, locales: List<String>, defaultLocale: String): StringKey {
        val values = LinkedHashMap<String, LocalizedValue>()
        for ((locale, value) in key.values) {
            if (locale !in locales) {
                fail("${key.position}: key '${key.name}' [$locale]: locale is not configured (locales: $locales)")
            }
            values[locale] = value
        }

        val defaultValue = values[defaultLocale]
            ?: fail("${key.position}: key '${key.name}' [$defaultLocale]: missing translation")

        for (locale in locales) {
            if (locale !in values) {
                if (key.allowNotTranslated) {
                    values[locale] = defaultValue
                } else {
                    fail(
                        "${key.position}: key '${key.name}' [$locale]: missing translation " +
                            "(add the translation or set allowNotTranslated: true on the key)",
                    )
                }
            }
        }

        val defaultArguments = argumentsOf(defaultValue)
        for ((locale, value) in values) {
            if (argumentsOf(value).toSet() != defaultArguments.toSet()) {
                fail(
                    "${key.position}: key '${key.name}' [$locale]: arguments ${argumentsOf(value)} " +
                        "differ from default locale '$defaultLocale' $defaultArguments",
                )
            }
        }

        val rich = values.values.any(::isRich)
        if (rich && values.values.any { it is LocalizedValue.Plural }) {
            fail("${key.position}: key '${key.name}': plurals cannot be mixed with rich text")
        }

        val coerced = values.mapValues { (_, value) ->
            when {
                rich -> when (value) {
                    is LocalizedValue.Plain -> LocalizedValue.Rich(listOf(RichNode.Text(value.template)))
                    is LocalizedValue.Rich -> value
                    is LocalizedValue.Plural -> fail("${key.position}: key '${key.name}': plurals cannot be mixed with rich text")
                }

                else -> when (value) {
                    is LocalizedValue.Plain -> value
                    is LocalizedValue.Rich -> LocalizedValue.Plain(flatten(value.nodes))
                    is LocalizedValue.Plural -> value
                }
            }
        }

        var orderedArguments = defaultArguments
        if (defaultValue is LocalizedValue.Plural) {
            orderedArguments = listOf("count") + orderedArguments.filterNot { it == "count" }
        }

        val arguments = orderedArguments.map { name ->
            KeyArgument(name, key.argumentTypes.getValue(name))
        }

        return StringKey(
            name = key.name,
            arguments = arguments,
            values = coerced,
            rich = rich,
        )
    }

    private fun isRich(value: LocalizedValue): Boolean = when (value) {
        is LocalizedValue.Plain -> false
        is LocalizedValue.Plural -> false
        is LocalizedValue.Rich -> value.nodes.any { it !is RichNode.Text }
    }

    private fun flatten(nodes: List<RichNode>): TextTemplate {
        val segments = mutableListOf<TextSegment>()
        for (node in nodes) {
            if (node !is RichNode.Text) {
                error("cannot flatten a styled node")
            }
            segments += node.template.segments
        }
        return TextTemplate(segments)
    }

    private fun argumentsOf(value: LocalizedValue): List<String> = when (value) {
        is LocalizedValue.Plain -> value.template.argumentNames()
        is LocalizedValue.Rich -> value.nodes.flatMap(::argumentsOf).distinct()
        is LocalizedValue.Plural -> {
            val names = value.forms.values.flatMap { it.argumentNames() }.distinct()
            listOf("count") + names.filterNot { it == "count" }
        }
    }

    private fun argumentsOf(node: RichNode): List<String> = when (node) {
        is RichNode.Text -> node.template.argumentNames()
        is RichNode.Styled -> node.text.argumentNames() + node.style.argumentNames()
        is RichNode.Container -> node.style.argumentNames() +
            (node.paragraph?.argumentNames() ?: emptyList()) +
            node.children.flatMap(::argumentsOf)
    }

    private fun RichStyle.argumentNames(): List<String> = listOfNotNull(
        bold.argumentName(),
        italic.argumentName(),
        underline.argumentName(),
        strike.argumentName(),
        weight.argumentName(),
        color.argumentName(),
        background.argumentName(),
        size.argumentName(),
        tracking.argumentName(),
        sup.argumentName(),
        sub.argumentName(),
    ) + listOfNotNull(
        (link as? RichLink.Click)?.handler,
        (link as? RichLink.UrlArg)?.name,
    )

    private fun RichParagraph.argumentNames(): List<String> = listOfNotNull(
        align.argumentName(),
        lineHeight.argumentName(),
        indent.argumentName(),
    )

    private fun <T> StyleValue<T>?.argumentName(): String? = (this as? StyleValue.Argument)?.name

    private fun parseFile(file: File): ParsedFile {
        val settings = LoadSettings.builder()
            .setLabel(file.name)
            .setAllowDuplicateKeys(false)
            .build()

        val root = try {
            Composer(settings, ParserImpl(settings, StreamReader(settings, file.readText())))
                .getSingleNode()
                .orElseThrow { fail("${file.name}: file is empty") }
        } catch (exception: KstringsException) {
            throw exception
        } catch (exception: RuntimeException) {
            throw KstringsException("${file.name}: ${exception.message}")
        }

        if (root !is MappingNode) {
            fail("${position(root)}: expected a map at the top level")
        }

        var locales: List<String>? = null
        var defaultLocale: String? = null
        var stringsNode: MappingNode? = null

        for (tuple in root.value) {
            val name = tuple.keyNode.asScalar("expected a top-level key")
            when (name) {
                "locales" -> locales = parseLocales(tuple.valueNode)
                "default" -> {
                    val tag = tuple.valueNode.asScalar("default must be a locale tag")
                    validateLocaleTag(tag, position(tuple.valueNode))
                    defaultLocale = tag
                }
                "strings" -> stringsNode = tuple.valueNode as? MappingNode
                    ?: fail("${position(tuple.valueNode)}: strings must be a map")
                else -> fail(
                    "${position(tuple.keyNode)}: unknown top-level key '$name' " +
                        "(expected locales, default or strings)",
                )
            }
        }

        val keys = stringsNode?.value.orEmpty().map(::parseKey)

        return ParsedFile(name = file.name, locales = locales, defaultLocale = defaultLocale, keys = keys)
    }

    private fun parseKey(tuple: org.snakeyaml.engine.v2.nodes.NodeTuple): RawKey {
        val name = tuple.keyNode.asScalar("expected a string key")
        val keyPosition = position(tuple.keyNode)
        validateKeyName(name, keyPosition)
        val valuesNode = tuple.valueNode as? MappingNode
            ?: fail("$keyPosition: key '$name': expected a map of locale to text")

        val argumentTypes = LinkedHashMap<String, ArgumentType>()
        var allowNotTranslated = false
        val values = LinkedHashMap<String, LocalizedValue>()

        for (valueTuple in valuesNode.value) {
            val property = valueTuple.keyNode.asScalar("expected a locale tag or $ALLOW_NOT_TRANSLATED")
            if (property == ALLOW_NOT_TRANSLATED) {
                allowNotTranslated = parseBoolean(valueTuple.valueNode, ALLOW_NOT_TRANSLATED)
                continue
            }
            val locale = property
            values[locale] = parseLocaleValue(
                node = valueTuple.valueNode,
                key = name,
                locale = locale,
                argumentTypes = argumentTypes,
            )
        }

        return RawKey(
            name = name,
            position = keyPosition,
            values = values,
            allowNotTranslated = allowNotTranslated,
            argumentTypes = argumentTypes,
        )
    }

    private fun parseLocaleValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): LocalizedValue = when (node) {
        is ScalarNode -> LocalizedValue.Plain(
            parseTemplate(node.value, key, locale, argumentTypes, at = position(node)),
        )

        is SequenceNode -> LocalizedValue.Rich(
            node.value.map { parseRichNode(it, key, locale, argumentTypes) },
        )

        is MappingNode -> parsePlural(node, key, locale, argumentTypes)

        else -> fail("${position(node)}: key '$key' [$locale]: unsupported value")
    }

    private fun parsePlural(
        node: MappingNode,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): LocalizedValue.Plural {
        val forms = LinkedHashMap<String, TextTemplate>()
        for (tuple in node.value) {
            val category = tuple.keyNode.asScalar("expected a plural category")
            if (category !in PLURAL_CATEGORIES) {
                fail("${position(tuple.keyNode)}: key '$key' [$locale]: unknown plural category '$category'")
            }
            val formNode = tuple.valueNode as? ScalarNode
                ?: fail("${position(tuple.valueNode)}: key '$key' [$locale]: rich plural forms are not supported yet")
            forms[category] = parseTemplate(
                text = formNode.value,
                key = key,
                locale = "$locale/$category",
                argumentTypes = argumentTypes,
                forcedTypes = mapOf("count" to ArgumentType.INT),
                at = position(formNode),
            )
        }
        if (forms.isEmpty()) {
            fail("${position(node)}: key '$key' [$locale]: plural entry needs at least one form")
        }
        registerArgument("count", ArgumentType.INT, key, locale, position(node), argumentTypes)
        return LocalizedValue.Plural(forms)
    }

    private fun parseRichNode(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichNode = when (node) {
        is ScalarNode -> RichNode.Text(
            parseTemplate(node.value, key, locale, argumentTypes, at = position(node)),
        )

        is MappingNode -> parseRichMap(node, key, locale, argumentTypes)

        else -> fail("${position(node)}: key '$key' [$locale]: unsupported rich text item")
    }

    private fun parseRichMap(
        node: MappingNode,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichNode {
        val entries = node.value
        if (entries.size == 1 && entries.first().valueNode is MappingNode) {
            val tuple = entries.first()
            val text = tuple.keyNode.asScalar("expected the styled text")
            val textTemplate = parseTemplate(text, key, locale, argumentTypes, at = position(tuple.keyNode))
            val style = parseStyle(tuple.valueNode as MappingNode, key, locale, argumentTypes)
            return RichNode.Styled(textTemplate, style)
        }

        val childrenNode = entries.firstOrNull { it.keyNode.scalarOrNull() == "children" }?.valueNode
        if (childrenNode !is SequenceNode) {
            fail("${position(node)}: key '$key' [$locale]: style item without content (add 'children' or use \"text\": { style })")
        }

        var style = RichStyle()
        var paragraph: RichParagraph? = null
        for (tuple in entries) {
            val name = tuple.keyNode.asScalar("expected a style attribute")
            when (name) {
                "children" -> Unit
                "para" -> paragraph = parseParagraph(tuple.valueNode as? MappingNode
                    ?: fail("${position(tuple.valueNode)}: key '$key' [$locale]: para must be a map"), key, locale, argumentTypes)
                else -> style = applyStyleAttribute(style, name, tuple.valueNode, key, locale, argumentTypes)
            }
        }
        val children = childrenNode.value.map { parseRichNode(it, key, locale, argumentTypes) }
        return RichNode.Container(style, paragraph, children)
    }

    private fun parseStyle(
        node: MappingNode,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichStyle {
        var style = RichStyle()
        for (tuple in node.value) {
            val name = tuple.keyNode.asScalar("expected a style attribute")
            style = applyStyleAttribute(style, name, tuple.valueNode, key, locale, argumentTypes)
        }
        return style
    }

    private fun applyStyleAttribute(
        style: RichStyle,
        name: String,
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichStyle = when (name) {
        "b" -> style.copy(bold = booleanValue(node, key, locale, argumentTypes))
        "i" -> style.copy(italic = booleanValue(node, key, locale, argumentTypes))
        "u" -> style.copy(underline = booleanValue(node, key, locale, argumentTypes))
        "s" -> style.copy(strike = booleanValue(node, key, locale, argumentTypes))
        "sup" -> style.copy(sup = booleanValue(node, key, locale, argumentTypes))
        "sub" -> style.copy(sub = booleanValue(node, key, locale, argumentTypes))
        "weight" -> style.copy(weight = weightValue(node, key, locale, argumentTypes))
        "color" -> style.copy(color = colorValue(node, key, locale, argumentTypes))
        "bg" -> style.copy(background = colorValue(node, key, locale, argumentTypes))
        "size" -> style.copy(size = sizeValue(node, key, locale, argumentTypes))
        "tracking" -> style.copy(tracking = sizeValue(node, key, locale, argumentTypes))
        "font" -> style.copy(font = fontValue(node, key, locale))
        "style" -> fail("${position(node)}: key '$key' [$locale]: named styles are not supported yet")
        "link" -> style.copy(link = linkValue(node, key, locale, argumentTypes))
        "onClick" -> style.copy(link = clickValue(node, key, locale, argumentTypes))
        "inline" -> fail("${position(node)}: key '$key' [$locale]: inline slots are not supported yet")
        "para" -> fail("${position(node)}: key '$key' [$locale]: 'para' is only allowed on containers")
        else -> fail("${position(node)}: key '$key' [$locale]: unknown style attribute '$name'")
    }

    private fun parseParagraph(
        node: MappingNode,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichParagraph {
        var paragraph = RichParagraph()
        for (tuple in node.value) {
            val name = tuple.keyNode.asScalar("expected a paragraph attribute")
            paragraph = when (name) {
                "align" -> paragraph.copy(align = alignValue(tuple.valueNode, key, locale, argumentTypes))
                "lineHeight" -> paragraph.copy(lineHeight = sizeValue(tuple.valueNode, key, locale, argumentTypes))
                "indent" -> paragraph.copy(indent = sizeValue(tuple.valueNode, key, locale, argumentTypes))
                else -> fail("${position(tuple.keyNode)}: key '$key' [$locale]: unknown paragraph attribute '$name'")
            }
        }
        return paragraph
    }

    private fun booleanValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue<Boolean> {
        val text = node.asScalar("attribute value must be a boolean")
        argument<Boolean>(text, ArgumentType.BOOLEAN, key, locale, node, argumentTypes)?.let { return it }
        return StyleValue.Literal(
            when (text.lowercase()) {
                "true" -> true
                "false" -> false
                else -> fail("${position(node)}: key '$key' [$locale]: expected true or false, got '$text'")
            },
        )
    }

    private fun weightValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue<Int> {
        val text = node.asScalar("weight must be an integer")
        argument<Int>(text, ArgumentType.INT, key, locale, node, argumentTypes)?.let { return it }
        val weight = text.toIntOrNull()
            ?: fail("${position(node)}: key '$key' [$locale]: weight must be an integer")
        if (weight !in 100..900) {
            fail("${position(node)}: key '$key' [$locale]: weight must be between 100 and 900")
        }
        return StyleValue.Literal(weight)
    }

    private fun colorValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue<ColorValue> {
        val text = node.asScalar("color must be a string")
        argument<ColorValue>(text, ArgumentType.STYLE_COLOR, key, locale, node, argumentTypes)?.let { return it }
        val match = COLOR_PATTERN.matchEntire(text)
            ?: fail("${position(node)}: key '$key' [$locale]: malformed color '$text' (write \"#RRGGBB\" or \"#AARRGGBB\")")
        val hex = match.groupValues[1]
        val argb = if (hex.length == 6) {
            0xFF000000L or hex.toLong(16)
        } else {
            hex.toLong(16)
        }
        return StyleValue.Literal(ColorValue(argb))
    }

    private fun sizeValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue<SizeValue> {
        val text = node.asScalar("size must be a string")
        argument<SizeValue>(text, ArgumentType.STYLE_SIZE, key, locale, node, argumentTypes)?.let { return it }
        val match = SIZE_PATTERN.matchEntire(text)
            ?: fail("${position(node)}: key '$key' [$locale]: malformed size '$text' (write \"20sp\" or \"1.5em\")")
        val value = match.groupValues[1].toFloatOrNull()
            ?: fail("${position(node)}: key '$key' [$locale]: malformed size '$text'")
        val unit = if (match.groupValues[2] == "em") SizeUnit.EM else SizeUnit.SP
        return StyleValue.Literal(SizeValue(value, unit))
    }

    private fun fontValue(node: Node, key: String, locale: String): FontValue {
        val text = node.asScalar("font must be a string").lowercase()
        return when (text) {
            "mono" -> FontValue.MONO
            "serif" -> FontValue.SERIF
            "sans" -> FontValue.SANS
            "cursive" -> FontValue.CURSIVE
            else -> fail("${position(node)}: key '$key' [$locale]: unknown font '$text'")
        }
    }

    private fun alignValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue<AlignValue> {
        val text = node.asScalar("align must be a string")
        if (text.isArgument()) {
            fail("${position(node)}: key '$key' [$locale]: align does not accept arguments")
        }
        return StyleValue.Literal(
            when (text.lowercase()) {
                "start" -> AlignValue.START
                "end" -> AlignValue.END
                "center" -> AlignValue.CENTER
                "justify" -> AlignValue.JUSTIFY
                else -> fail("${position(node)}: key '$key' [$locale]: unknown align '$text'")
            },
        )
    }

    private fun literalString(node: Node, key: String, locale: String, attribute: String): String {
        val text = node.asScalar("$attribute must be a string")
        if (text.isArgument()) {
            fail("${position(node)}: key '$key' [$locale]: $attribute does not accept arguments")
        }
        return text
    }

    private fun linkValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichLink {
        val text = node.asScalar("link must be a string")
        if (text.isArgument()) {
            val name = argumentName(text, key, locale, position(node), argumentTypes, ArgumentType.STRING)
            return RichLink.UrlArg(name)
        }
        return RichLink.Url(text)
    }

    private fun clickValue(
        node: Node,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): RichLink {
        val text = node.asScalar("onClick must be an argument")
        if (!text.isArgument()) {
            fail("${position(node)}: key '$key' [$locale]: onClick must be an argument like \"{handler}\"")
        }
        val name = argumentName(text, key, locale, position(node), argumentTypes, ArgumentType.UNIT)
        return RichLink.Click(name)
    }

    private fun <T> argument(
        text: String,
        type: ArgumentType,
        key: String,
        locale: String,
        node: Node,
        argumentTypes: MutableMap<String, ArgumentType>,
    ): StyleValue.Argument<T>? {
        if (!text.isArgument()) return null
        val name = argumentName(text, key, locale, position(node), argumentTypes, type)
        return StyleValue.Argument(name)
    }

    private fun String.isArgument(): Boolean = startsWith("{") && endsWith("}")

    private fun argumentName(
        raw: String,
        key: String,
        locale: String,
        at: String,
        argumentTypes: MutableMap<String, ArgumentType>,
        type: ArgumentType,
    ): String {
        val content = raw.removePrefix("{").removeSuffix("}")
        if (content.isEmpty()) {
            fail("$at: key '$key' [$locale]: empty placeholder '{}'")
        }
        val name = normalizeArgumentName(content, key, locale, at)
        registerArgument(name, type, key, locale, at, argumentTypes)
        return name
    }

    private fun parseTemplate(
        text: String,
        key: String,
        locale: String,
        argumentTypes: MutableMap<String, ArgumentType>,
        forcedTypes: Map<String, ArgumentType> = emptyMap(),
        at: String,
    ): TextTemplate {
        val segments = mutableListOf<TextSegment>()
        val literal = StringBuilder()
        var index = 0
        while (index < text.length) {
            when (val character = text[index]) {
                '{' -> {
                    if (index + 1 < text.length && text[index + 1] == '{') {
                        literal.append('{')
                        index += 2
                        continue
                    }
                    if (literal.isNotEmpty()) {
                        segments += TextSegment.Literal(literal.toString())
                        literal.clear()
                    }
                    val end = text.indexOf('}', index + 1)
                    if (end < 0) {
                        fail("$at: key '$key' [$locale]: unclosed '{'")
                    }
                    val rawName = text.substring(index + 1, end)
                    if (rawName.isEmpty()) {
                        fail("$at: key '$key' [$locale]: empty placeholder '{}'")
                    }
                    if ('{' in rawName) {
                        fail("$at: key '$key' [$locale]: unbalanced braces in placeholder '{$rawName}'")
                    }
                    val name = normalizeArgumentName(rawName, key, locale, at)
                    val type = forcedTypes[name] ?: ArgumentType.STRING
                    val existing = argumentTypes[name]
                    if (existing != null && existing != type && existing !in setOf(ArgumentType.STRING, ArgumentType.INT)) {
                        fail("$at: key '$key' [$locale]: argument '$name' is used as $type and cannot be interpolated")
                    }
                    registerArgument(name, existing ?: type, key, locale, at, argumentTypes)
                    segments += TextSegment.Argument(name)
                    index = end + 1
                }

                '}' -> {
                    if (index + 1 < text.length && text[index + 1] == '}') {
                        literal.append('}')
                        index += 2
                        continue
                    }
                    fail("$at: key '$key' [$locale]: unbalanced '}' (write '}}' for a literal brace)")
                }

                else -> {
                    literal.append(character)
                    index++
                }
            }
        }
        if (literal.isNotEmpty()) {
            segments += TextSegment.Literal(literal.toString())
        }
        return TextTemplate(segments)
    }

    private fun registerArgument(
        name: String,
        type: ArgumentType,
        key: String,
        locale: String,
        at: String,
        argumentTypes: MutableMap<String, ArgumentType>,
    ) {
        val existing = argumentTypes[name]
        if (existing != null && existing != type) {
            fail("$at: key '$key' [$locale]: argument '$name' is used as $type but already used as $existing")
        }
        argumentTypes[name] = type
    }

    private fun normalizeArgumentName(raw: String, key: String, locale: String, at: String): String {
        if (!raw.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            fail("$at: key '$key' [$locale]: invalid argument name '{$raw}'")
        }
        val parts = raw.split('-').filter { it.isNotEmpty() }
        if (parts.isEmpty()) {
            fail("$at: key '$key' [$locale]: invalid argument name '{$raw}'")
        }
        val name = parts.first() + parts.drop(1).joinToString("") { part ->
            part.replaceFirstChar { it.uppercaseChar() }
        }
        if (!name.matches(ARGUMENT_PATTERN) || name in KOTLIN_HARD_KEYWORDS) {
            fail("$at: key '$key' [$locale]: invalid argument name '{$raw}'")
        }
        return name
    }

    private fun parseLocales(node: Node): List<String> {
        val sequence = node as? SequenceNode
            ?: fail("${position(node)}: locales must be a list of locale tags")
        return sequence.value.map {
            val tag = it.asScalar("locale tags must be strings")
            validateLocaleTag(tag, position(it))
            tag
        }
    }

    private fun validateLocaleTag(tag: String, at: String? = null) {
        val prefix = at?.let { "$it: " } ?: ""
        if (tag.isBlank()) {
            fail("${prefix}locale must not be empty")
        }
        if (!tag.matches(LOCALE_PATTERN)) {
            fail("${prefix}unknown locale '$tag'")
        }
        if (Locale.forLanguageTag(tag).toLanguageTag() == "und") {
            fail("${prefix}unknown locale '$tag'")
        }
    }

    private fun validateKeyName(name: String, at: String) {
        if (!name.matches(KEY_PATTERN)) {
            fail("$at: invalid key '$name' (must match ${KEY_PATTERN.pattern})")
        }
        if (name in RESERVED_KEYS) {
            fail("$at: key '$name': reserved key")
        }
        if (name in KOTLIN_HARD_KEYWORDS) {
            fail("$at: key '$name': Kotlin keyword")
        }
    }

    private fun parseBoolean(node: Node, name: String): Boolean {
        val text = node.asScalar("$name must be true or false")
        return when (text.lowercase()) {
            "true" -> true
            "false" -> false
            else -> fail("${position(node)}: $name must be true or false")
        }
    }

    private fun TextTemplate.argumentNames(): List<String> =
        segments.filterIsInstance<TextSegment.Argument>().map { it.name }.distinct()

    private fun Node.asScalar(message: String): String {
        val scalar = this as? ScalarNode ?: fail("${position(this)}: $message")
        return scalar.value
    }

    private fun Node.scalarOrNull(): String? = (this as? ScalarNode)?.value

    private fun position(node: Node): String {
        val mark = node.startMark.orElse(null) ?: return "<unknown position>"
        return "${mark.name}:${mark.line + 1}:${mark.column + 1}"
    }

    private fun fail(message: String): Nothing = throw KstringsException(message)

    private fun <T> List<ParsedFile>.declaredValues(selector: (ParsedFile) -> T?): T? =
        mapNotNull(selector).firstOrNull()

    private data class ParsedFile(
        val name: String,
        val locales: List<String>?,
        val defaultLocale: String?,
        val keys: List<RawKey>,
    )

    private data class RawKey(
        val name: String,
        val position: String,
        val values: Map<String, LocalizedValue>,
        val allowNotTranslated: Boolean,
        val argumentTypes: Map<String, ArgumentType>,
    )

    private companion object {
        const val ALLOW_NOT_TRANSLATED = "allowNotTranslated"
        val PLURAL_CATEGORIES = setOf("zero", "one", "two", "few", "many", "other")
        val KEY_PATTERN = Regex("[a-z][A-Za-z0-9]*")
        val ARGUMENT_PATTERN = Regex("[a-zA-Z_][a-zA-Z0-9_]*")
        val LOCALE_PATTERN = Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{1,8})*")
        val COLOR_PATTERN = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
        val SIZE_PATTERN = Regex("(\\d+(?:\\.\\d+)?)(sp|em)")
        val RESERVED_KEYS = setOf("global", "bundle", "current")
        val KOTLIN_HARD_KEYWORDS = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
            "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
            "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        )
    }
}
