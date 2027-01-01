package dk.kildahl.cra.android

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.TextView
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w412dp-h912dp-mdpi")
class BrowserInteractionTest {
    private fun View.views(): Sequence<View> = sequence {
        if (visibility != View.VISIBLE) return@sequence
        yield(this@views)
        if (this@views is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).views())
        }
    }

    private fun View.find(label: String) =
        views().firstOrNull { it.contentDescription == label || (it as? TextView)?.text?.toString() == label }

    private fun View.tap(label: String) {
        var item = checkNotNull(find(label)) { "Missing $label" }
        while (!item.isClickable) item = item.parent as View
        assertTrue(item.performClick())
    }

    private fun MainActivity.sheet(): View = checkNotNull(ui.activeSheet).window!!.decorView

    private fun View.layoutAt(width: Int = 412, height: Int = 840) {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
        layout(0, 0, width, measuredHeight)
    }

    @Test
    fun clearingLibrarySearchRestoresResultsWithoutDeletingOrMarkingThemRead() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.store.addToReadingList("https://example.org", "Mountain trails")
            host.showLibrary(R.string.reading_list)
            val panel = host.sheet()
            panel.layoutAt()
            val search = panel.views().filterIsInstance<EditText>().single()
            search.setText("seaside")
            panel.layoutAt()
            assertTrue(panel.find("No matching pages") != null)
            assertTrue(panel.find("Clear all") == null)
            panel.tap("Clear search")
            panel.layoutAt()
            assertTrue(search.text.isEmpty())
            assertTrue(panel.find("Unread") != null)
            assertFalse(host.store.readingList.single().isRead)
            panel.tap("Mountain trails")
            assertTrue(host.store.readingList.single().isRead)
            host.showLibrary(R.string.reading_list)
            host.sheet().layoutAt()
            assertTrue(host.sheet().find("Read") != null)
        }
    }

    @Test
    fun narrowingTheOverviewKeepsTheSelectedSpaceVisible() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            repeat(5) { host.store.createSpace("Space $it") }
            host.switchSpace(host.store.spaces.last())
            val overview = TabOverview(host)
            overview.layoutAt(880, 380)
            val strip = overview.views().filterIsInstance<HorizontalScrollView>().single()
            val chip = checkNotNull(strip.find("Space 4")).parent as View
            assertTrue(chip.right <= strip.width)
            overview.layoutAt(412, 840)
            assertTrue(chip.right <= strip.width + strip.scrollX)
            assertTrue(chip.left >= strip.scrollX)
        }
    }

    @Test
    fun overviewRevealsSelectedTabOnOpenAndAfterFiltering() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            val store = host.store
            repeat(64) { store.tabs += BrowserTab(url = "https://example.org/$it", title = "Story $it") }
            store.select(store.tabs.last().id)
            host.showTabs()
            val root = host.window.decorView
            val grid = root.views().filterIsInstance<GridView>().single()
            fun layout() {
                shadowOf(host.mainLooper).idleFor(Duration.ofMillis(250))
                root.layoutAt()
            }
            layout()
            assertTrue(grid.find("Story 63") != null)
            root.tap("Search tabs")
            val query = root.views().filterIsInstance<EditText>().single()
            query.setText("Story 12")
            layout()
            assertEquals(1, grid.count)
            assertTrue(grid.find("Story 12") != null)
            root.tap("Clear search")
            layout()
            assertEquals(64, grid.count)
            assertTrue(grid.find("Story 63") != null)
            query.setText("missing")
            layout()
            assertTrue(root.find("No matching tabs") != null)
            root.tap("End search")
            layout()
            assertTrue(grid.find("Story 63") != null)
        }
    }

    @Test
    fun searchPreviewsTheConfiguredEngineAndAnAddressThenReusesTheOpenTab() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.showSettings()
            val settings = host.sheet()
            settings.tap("Default search engine")
            settings.tap("Bing")
            settings.tap("Search after identification")
            settings.tap("Google")
            assertEquals(SearchEngine.Google, host.preferences.lookupEngine)
            val target = host.store.open("https://example.org/guide")
            host.store.update(target.id, title = "A guide")
            host.showSearch(true)
            val panel = host.sheet()
            val field = panel.views().filterIsInstance<EditText>().single()
            assertTrue(field.hasFocus())
            field.setText("glacier")
            assertTrue(panel.find("Search with Bing") != null)
            assertTrue(panel.find("A guide") == null)
            field.setText("example.org")
            assertTrue(panel.find("Open example.org") != null)
            panel.tap("Clear address")
            assertTrue(field.text.isEmpty())
            assertTrue(field.hasFocus())
            assertTrue(panel.find("Identify an object") != null)
            panel.tap("A guide")
            assertEquals(target.id, host.store.selectedId)
            assertEquals(1, host.activeTabCount)
            host.showSearch()
            val address = host.sheet().views().filterIsInstance<EditText>().single()
            assertEquals(0, address.selectionStart)
            assertEquals(target.url.length, address.selectionEnd)
        }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h480dp-mdpi")
    fun shortWindowsKeepTheHomeTitleAndTypedAddressVisible() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.switchPrivacy()
            val root = host.window.decorView
            root.layoutAt(320, 480)
            val back = checkNotNull(root.find("Regular browsing"))
            val title = checkNotNull(root.find("Private browsing"))
            val label = IntArray(2)
            val heading = IntArray(2)
            back.getLocationInWindow(label)
            title.getLocationInWindow(heading)
            assertTrue(label[1] + back.height <= heading[1] + title.paddingTop)
            host.showSearch(true)
            val panel = host.sheet()
            val input = panel.views().filterIsInstance<EditText>().single()
            input.setText("mountain")
            panel.layoutAt(320, 136)
            assertTrue(input.width - input.compoundPaddingLeft - input.compoundPaddingRight >= 60)
            assertTrue(input.height >= 48)
            assertTrue(panel.find("Go") != null)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-w320dp-h610dp-mdpi", fontScale = 1.4f)
    fun privateHomeKeepsTheReturnLabelAndPrivacyExplanationReadableWithLargeText() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.switchPrivacy()
            val root = host.window.decorView
            root.layoutAt(320, 610)
            val back = root.find("Regular browsing") as TextView
            assertEquals(0, back.layout.getEllipsisCount(0))
            val detail = checkNotNull(root.find(host.getString(R.string.home_private_detail)))
            val footer = checkNotNull(root.find("New private tab"))
            val position = IntArray(2)
            detail.getLocationInWindow(position)
            val bottom = position[1] + detail.height
            footer.getLocationInWindow(position)
            assertTrue(bottom <= position[1] - 10)
        }
    }

    @Test
    fun stoppingAnUncommittedNavigationKeepsThePageThatIsStillVisible() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            val visible = "https://one.example/article"
            val pending = "https://two.example/next"
            host.navigate(visible, false)
            val page = checkNotNull(host.currentWebView)
            assertEquals(visible, page.url)
            page.webViewClient.onPageStarted(page, pending, null)
            checkNotNull(page.webChromeClient).onProgressChanged(page, 23)
            host.window.decorView.tap("Stop loading")
            assertEquals(visible, host.store.selected?.url)
            assertTrue(host.window.decorView.find("one.example") != null)
            host.goHome()
            host.selectTab(checkNotNull(host.store.selected))
            assertEquals(visible, host.currentWebView?.url)
        }
    }

    @Test
    fun loadingDoesNotShiftThePageAndReloadBecomesStop() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.preferences.addressBarAtBottom = false
            host.navigate("example.org", false)
            val page = checkNotNull(host.currentWebView)
            val client = checkNotNull(page.webChromeClient)
            val root = host.window.decorView
            root.layoutAt()
            val initial = page.height
            client.onProgressChanged(page, 42)
            root.layoutAt()
            assertEquals(initial, page.height)
            root.tap("Stop loading")
            assertTrue(root.find("Reload") != null)
            client.onProgressChanged(page, 85)
            client.onProgressChanged(page, 100)
            root.layoutAt()
            assertEquals(initial, page.height)
            assertTrue(root.find("Reload") != null)
        }
    }

    @Test
    fun privateModeKeepsRegularContentOutOfHomeSheetsAndSuggestions() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.store.addHistory("https://regular.example", "Regular page")
            host.preferences.privateTabsLocked = true
            host.switchPrivacy()
            assertTrue(host.window.decorView.find("Regular page") == null)
            host.showMenu()
            assertTrue(host.sheet().find("Library") == null)
            host.showSearch(true)
            assertTrue(host.sheet().find("Regular page") == null)
            val window = host.ui.activeSheet!!.window!!
            assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    @Test
    fun continueBrowsingReturnsToTheSelectedCopyEvenAfterOtherVisits() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            val url = "https://example.org/story"
            val store = host.store
            store.open(url)
            val reading = store.open(url)
            store.addHistory(url, "Current story")
            repeat(4) { store.addHistory("https://other.example/$it", "Background page $it") }
            host.goHome()
            val titles = host.window.decorView.views().filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(titles.indexOf("Current story") in 0 until titles.indexOf("Background page 3"))
            assertFalse("Background page 1" in titles)
            host.window.decorView.tap("Current story")
            assertEquals(reading.id, store.selectedId)
            assertFalse(host.onHome)
        }
    }

    @Test
    fun dragFromSheetGripDismissesButCancelledDragStaysOpen() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val host = activity.get()
            host.showMenu()
            val dialog = checkNotNull(host.ui.activeSheet)
            val panel = dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            panel.layoutAt()
            fun drag(end: Int) {
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, end)) {
                    val y = if (action == MotionEvent.ACTION_DOWN) 12f else 115f
                    val event = MotionEvent.obtain(0, 0, action, 206f, y, 0)
                    panel.dispatchTouchEvent(event)
                    event.recycle()
                }
            }
            drag(MotionEvent.ACTION_CANCEL)
            assertTrue(dialog.isShowing)
            drag(MotionEvent.ACTION_UP)
            assertFalse(dialog.isShowing)
        }
    }
}
