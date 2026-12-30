package com.argoagentic.hex.textfix

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** The text selection menu (PROCESS_TEXT) needs the exported activity with a label and text filter. */
class TextFixManifestTest {
    private fun activity(): Element {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = manifest.getElementsByTagName("activity")
        for (i in 0 until activities.length) {
            val element = activities.item(i) as Element
            if (element.getAttribute("android:name").endsWith("TextFixActivity")) return element
        }
        error("TextFixActivity is missing from the manifest")
    }

    private fun androidAttr(element: Element, name: String) = element.getAttribute("android:$name")

    @Test fun textFixIsExportedWithALabelAndIconForTheSelectionMenu() {
        val activity = activity()
        assertEquals("true", androidAttr(activity, "exported"))
        assertEquals("@string/text_fix_label", androidAttr(activity, "label"))
        assertEquals("@drawable/hex_mark", androidAttr(activity, "icon"))
    }

    @Test fun processTextFilterOffersTextPlainWithPriority() {
        val activity = activity()
        val filters = activity.getElementsByTagName("intent-filter")
        var found = false
        for (i in 0 until filters.length) {
            val filter = filters.item(i) as Element
            val actions = filter.getElementsByTagName("action")
            val hasProcess = (0 until actions.length).any {
                androidAttr(actions.item(it) as Element, "name") == "android.intent.action.PROCESS_TEXT"
            }
            if (!hasProcess) continue
            found = true
            assertEquals("@string/text_fix_label", androidAttr(filter, "label"))
            assertEquals("1000", androidAttr(filter, "priority"))
            val data = filter.getElementsByTagName("data")
            val mimes = (0 until data.length).map { androidAttr(data.item(it) as Element, "mimeType") }
            assertTrue(mimes.toString(), "text/plain" in mimes && "text/*" in mimes)
            val categories = filter.getElementsByTagName("category")
            val hasDefault = (0 until categories.length).any {
                androidAttr(categories.item(it) as Element, "name") == "android.intent.category.DEFAULT"
            }
            assertTrue("PROCESS_TEXT needs the DEFAULT category", hasDefault)
        }
        assertTrue("PROCESS_TEXT filter is missing", found)
    }
}
