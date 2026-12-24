package aob.gis.wfs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class XmlReaderTest {
    @Test
    fun readsElementsAttributesAndText() {
        val root = XmlReader(
            """<?xml version="1.0"?>
            <!DOCTYPE a [<!ENTITY x "y">]>
            <!-- <b> -->
            <ns:a xmlns:ns="http://x" ns:k='1 &gt; "0"' ><b/>one &amp; <![CDATA[<two>]]><c d="e" >&#231;&#x1F600;&unknown; & </c ></ns:a>
            """,
        ).read()
        assertEquals("a", root.name)
        assertEquals("1 > \"0\"", root.attributes["k"])
        assertEquals("one & <two>", root.text)
        assertEquals(listOf("b", "c"), root.children.map { it.name })
        assertEquals("ç😀&unknown; &", root.child("c")?.text)
    }

    @Test
    fun findsElementsAtAnyDepth() {
        val root = XmlReader("<a><b><c>1</c></b><c>2</c></a>").read()
        assertEquals(listOf("1", "2"), root.all("c").map { it.text })
    }

    @Test
    fun rejectsDamagedText() {
        for (text in listOf("", "text", "<a>", "<a><b></a>", "<a b></a>", "<a b=c/>", "<a b='c/>", "</a>", "<a", "<!-- a", "<a><![CDATA[")) {
            assertFailsWith<WfsException>(text) { XmlReader(text).read() }
        }
    }
}
