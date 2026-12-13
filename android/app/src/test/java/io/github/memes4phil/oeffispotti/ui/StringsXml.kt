package io.github.memes4phil.oeffispotti.ui

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.ui.model.Lang
import io.github.memes4phil.oeffispotti.ui.model.UiText
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * The app's string files read on the plain JVM, so that label functions are tested against the real German and
 * English wording without a device. Resource ids are mapped to names through the generated R class.
 */
class StringsXml private constructor(
    val strings: Map<String, String>,
    val plurals: Map<String, Map<String, String>>,
    val untranslatable: Set<String>,
) {
    fun resolve(text: UiText): String = text.resolve(
        { id -> strings[stringName(id)] ?: error("no string ${stringName(id)}") },
        { id, n ->
            val forms = plurals[pluralName(id)] ?: error("no plurals ${pluralName(id)}")
            forms[if (n == 1) "one" else "other"] ?: forms.getValue("other")
        },
    )

    /** Resolves in German with the English file as fallback for untranslatable strings, as Android does. */
    fun withFallback(base: StringsXml): StringsXml =
        StringsXml(base.strings + strings, base.plurals + plurals, base.untranslatable)

    companion object {
        /** The res folder; Gradle runs unit tests in the module directory, the other two cover the repository layout. */
        private val resDir: File by lazy {
            listOf(File("src/main/res"), File("app/src/main/res"), File("android/app/src/main/res")).first { it.isDirectory }
        }

        fun file(folder: String): File = File(resDir, "$folder/strings.xml")

        val EN: StringsXml by lazy { load(file("values")) }
        val DE: StringsXml by lazy { load(file("values-de")).withFallback(EN) }

        /** The German file alone, without fallback, for the completeness test. */
        val DE_ONLY: StringsXml by lazy { load(file("values-de")) }

        fun of(lang: Lang): StringsXml = if (lang == Lang.DE) DE else EN

        fun load(file: File): StringsXml {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val strings = LinkedHashMap<String, String>()
            val plurals = LinkedHashMap<String, Map<String, String>>()
            val untranslatable = HashSet<String>()
            val root = doc.documentElement
            val nodes = root.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                val name = e.getAttribute("name")
                when (e.tagName) {
                    "string" -> {
                        strings[name] = unescape(e.textContent)
                        if (e.getAttribute("translatable") == "false") untranslatable += name
                    }
                    "plurals" -> {
                        val forms = LinkedHashMap<String, String>()
                        val items = e.getElementsByTagName("item")
                        for (k in 0 until items.length) {
                            val item = items.item(k) as Element
                            forms[item.getAttribute("quantity")] = unescape(item.textContent)
                        }
                        plurals[name] = forms
                    }
                }
            }
            return StringsXml(strings, plurals, untranslatable)
        }

        /** Android's string unescaping, as far as the app's files need it. */
        private fun unescape(raw: String): String {
            var s = raw.trim()
            if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
            return s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("\\@", "@").replace("\\?", "?")
        }

        private val stringNames: Map<Int, String> by lazy { names(R.string::class.java) }
        private val pluralNames: Map<Int, String> by lazy { names(R.plurals::class.java) }

        private fun names(c: Class<*>): Map<Int, String> = c.fields.associate { it.getInt(null) to it.name }

        fun stringName(id: Int): String = stringNames[id] ?: error("unknown string id $id")

        fun pluralName(id: Int): String = pluralNames[id] ?: error("unknown plurals id $id")
    }
}

/** Shorthand: the text in both languages, German first. */
fun UiText.inBoth(): Pair<String, String> = StringsXml.DE.resolve(this) to StringsXml.EN.resolve(this)
