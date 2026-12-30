package com.argoagentic.hex.keyboard

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The strip's menu key sits right beside the Hex key, so an arrow on it reads as pointing at the Hex key, and
 * a tap meant for the menu starts a dictation instead (#3189). */
class MenuKeyLabelTest {
    private fun strings(name: String): Map<String, String> =
        File("src/main/res").listFiles().orEmpty().filter { it.name.startsWith("values") }.mapNotNull { dir ->
            val file = File(dir, "strings_keyboard.xml").takeIf { it.isFile } ?: return@mapNotNull null
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
                .firstOrNull { it.getAttribute("name") == name }?.let { dir.name to it.textContent }
        }.toMap()

    private fun labels(): Map<String, String> = strings("keyboard_menu_open")

    @Test fun theMenuKeyPointsNowhereInAnyLanguage() {
        val labels = labels()
        assertTrue(labels.keys.toString(), "values" in labels)
        for ((dir, label) in labels) {
            val text = label.trim().trim('"').trim()
            assertFalse("$dir: $label", text.any { it in "›>→»▸" })
        }
    }

    @Test fun theMenuKeyShowsThreeDotsInEveryLanguage() {
        val labels = labels()
        assertTrue(labels.keys.toString(), "values" in labels)
        for ((dir, label) in labels) assertEquals(dir, "...", label.trim())
    }

    @Test fun theRussianHintNamesTheHexagon() {
        assertEquals("Нажми гексагон или микрофон", strings("keyboard_hint_hold")["values-ru"])
    }
}
