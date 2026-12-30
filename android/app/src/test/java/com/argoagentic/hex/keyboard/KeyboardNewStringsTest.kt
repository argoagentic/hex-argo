package com.argoagentic.hex.keyboard

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardNewStringsTest {
    private val locales = listOf("values", "values-ru", "values-de", "values-tr", "values-zh-rCN")
    private val keyboardKeys = listOf("keyboard_speak", "keyboard_menu_stats", "stats_manual", "stats_saved",
        "stats_note", "stats_reset", "gigaam_update_yes", "gigaam_update_no", "keyboard_menu_message",
        "messages_empty", "messages_open")

    private fun keys(dir: String, file: String): Set<String> {
        val f = File("src/main/res/$dir/$file")
        if (!f.isFile) return emptySet()
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string")
        return (0 until nodes.length).map { (nodes.item(it) as org.w3c.dom.Element).getAttribute("name") }.toSet()
    }

    @Test fun everyUiLanguageTranslatesTheNewKeyboardStrings() {
        for (locale in locales) {
            val present = keys(locale, "strings_keyboard.xml") + keys(locale, "strings.xml")
            for (key in keyboardKeys) assertTrue("$locale is missing $key", key in present)
            for (key in listOf("keyboard_clipboard_back", "settings_privacy_words", "settings_privacy_stats"))
                assertTrue("$locale is missing $key", key in present)
        }
    }

    @Test fun clipboardShowsBackOnlyWithMoreThanOneEntry() {
        assertTrue(!ClipboardPage.backVisible(0))
        assertTrue(!ClipboardPage.backVisible(1))
        assertTrue(ClipboardPage.backVisible(2))
    }
}
