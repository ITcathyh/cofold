package dk.kildahl.cra.android

import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdentifyTest {
    @Test
    fun enginesEncodeOnlyTheQueryAndLeaveAddressesAlone() {
        val prefixes = mapOf(
            SearchEngine.DuckDuckGo to "https://duckduckgo.com/?q=",
            SearchEngine.Google to "https://www.google.com/search?q=",
            SearchEngine.Bing to "https://www.bing.com/search?q=",
            SearchEngine.Baidu to "https://www.baidu.com/s?wd=",
        )
        for ((engine, prefix) in prefixes) {
            assertEquals(prefix + "%E9%92%9F+%26+%2B%23", BrowserSearch.destination(" 钟 & +# ", engine))
            assertEquals("https://example.org/x?q=a%20b", BrowserSearch.destination("example.org/x?q=a%20b", engine))
            assertEquals(BrowserSearch.homeUrl, BrowserSearch.destination("javascript:alert(1)", engine))
            assertEquals(engine, SearchEngine.saved(engine.name))
        }
        assertNull(SearchEngine.saved(null))
        assertNull(SearchEngine.saved("retired"))
    }

    @Test
    fun matchesUseUnsignedProbabilitiesAndSkipWeakOrRepeatedNames() {
        val names = listOf("fox", "clock", "clock", "owl", "face", "panda", "ring")
        val scores = byteArrayOf(25, 128.toByte(), 29, 27, 26, 28, 0)
        assertEquals(listOf("clock", "panda", "owl"), ObjectClassifier.matches(names, scores))
        assertEquals(emptyList(), ObjectClassifier.matches(names, byteArrayOf(25, 9, 2, 0, 0, 1, 7)))
        assertEquals(listOf("clock"), ObjectClassifier.matches(names, byteArrayOf(1, 200.toByte(), 32, 0, 0, 1, 7)))
    }

    @Test
    fun englishLabelsAlignWithTheBundledModel() {
        val source = File("src/main")
        val labels = ZipFile(File(source, "assets/efficientnet_lite0.tflite")).use { model ->
            model.getInputStream(model.getEntry("labels_without_background.txt")).bufferedReader().readLines()
        }
        assertEquals(labels, File(source, "res/raw/object_labels.txt").readLines())
    }

    @Test
    fun chineseLabelsMatchTheEnglishClassOrder() {
        val labels = File("src/main/res/raw/object_labels.txt").readLines()
        val chinese = File("src/main/res/raw-zh/object_labels.txt").readLines()
        assertEquals(labels.size, chinese.size)
        assertTrue(chinese.none { it.isBlank() })
        for ((name, translated) in mapOf("goldfish" to "金鱼", "analog clock" to "指针钟",
            "wall clock" to "挂钟", "banana" to "香蕉", "toilet tissue" to "卫生纸")) {
            assertEquals(translated, chinese[labels.indexOf(name)])
        }
    }
}
