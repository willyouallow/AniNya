package com.aninya.testing

import com.aninya.core.common.MessageResolver
import com.aninya.core.common.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Resolve the actual default strings without an Android process or a mocked Resources object. */
class JvmMessages : MessageResolver {
    private val messages = buildMap<Int, String> {
        val folder = File(requireNotNull(System.getProperty("aninya.strings")))
        for (file in folder.listFiles().orEmpty().filter { it.extension == "xml" }) {
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            val ids = R.string::class.java.fields.associate { it.name to it.getInt(null) }
            for (i in 0 until nodes.length) {
                val node = nodes.item(i)
                val name = node.attributes.getNamedItem("name").nodeValue
                val value = node.textContent.removeSurrounding("\"").replace("\\n", "\n").replace("\\'", "'")
                put(ids.getValue(name), value)
            }
        }
    }

    override fun resolve(id: Int, args: Array<out Any?>): String {
        val format = messages.getValue(id)
        return if (args.isEmpty()) format else String.format(Locale.forLanguageTag("ru"), format, *args)
    }
}
