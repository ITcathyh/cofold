package dk.kildahl.cra.android

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridView
import android.widget.ListView

// This runner is compiled into an isolated benchmark APK only.
class BrowserPerf : Instrumentation() {
    private val results = Bundle()
    private val queries = listOf("", "p", "pa", "page", "page 3", "page 31", "京都", "search", "not-found", "site90")
    private val urls = List(1000) { i ->
        val host = if (i % 10 == 0) "img.doubleclick.net" else "cdn$i.assets.example"
        "https://$host/images/2026/12/31/banner-$i.webp?width=440&height=360&locale=zh-CN"
    }

    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        try {
            val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            waitForIdleSync()
            runOnMainSync { populate(host.store) }
            repeat(9) { i ->
                runOnMainSync { measureModel(host.store, i) }
                runOnMainSync { measureUi(host, i) }
                waitForIdleSync()
            }
            runOnMainSync { host.finish() }
            finish(Activity.RESULT_OK, results)
        } catch (error: Throwable) {
            results.putString("failure", error.stackTraceToString())
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    private fun populate(store: BrowserStore) {
        store.tabs.clear()
        store.archived.clear()
        store.history.clear()
        store.bookmarks.clear()
        repeat(64) { i ->
            store.tabs += BrowserTab("tab$i", "https://site$i.example/news", "Page $i 京都", i.toLong())
        }
        repeat(500) { i ->
            store.history += HistoryEntry("https://history$i.example/docs", "History $i", 1700000000000L + i)
        }
        repeat(600) { i ->
            store.bookmarks += Bookmark("saved$i", "https://site$i.example/index", "Bookmark $i", i.toLong())
        }
        store.select("tab0")
        store.flushSaves()
    }

    private fun measureModel(store: BrowserStore, iteration: Int) {
        measure("typing", iteration) {
            var count = 0
            repeat(10) { for (term in queries) count += store.suggestions(term, false).size }
            check(count > 0)
        }
        measure("filter", iteration) {
            repeat(5) { check(urls.count(AdBlocker::blocks) == 100) }
        }
        measure("navigation", iteration) {
            repeat(32) { i ->
                val id = "tab$i"
                store.select(id)
                store.update(id, "https://site$i.example/news/$iteration")
                store.update(id, title = "Page $i 京都 $iteration")
                store.addHistory("https://history$i.example/docs", "History $i")
            }
            store.flushSaves()
        }
        val batch = BrowserStore::class.java.methods.firstOrNull { it.name == "closeOthers" }
        measure("close", iteration) {
            val selected = store.selectedId!!
            val others = store.pages(BrowserSpace.defaultId, false).filter { it.id != selected }
            if (batch != null) batch.invoke(store, others)
            else others.forEach { store.archive(it.id) }
            store.flushSaves()
        }
        check(store.tabs.single().id == "tab31" && store.archived.size == 63)
        populate(store)
    }

    private fun measureUi(host: MainActivity, iteration: Int) {
        val content = host.findViewById<View>(android.R.id.content)
        fun layout(view: View) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(content.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(content.height, if (view === content) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
        measure("library", iteration) {
            host.showLibrary(R.string.history)
            val panel = host.ui.activeSheet!!.window!!.decorView
            layout(panel)
            check(find(panel, ListView::class.java)!!.childCount > 0)
        }
        host.ui.activeSheet!!.dismiss()
        host.showSearch()
        val dialog = host.ui.activeSheet!!
        val panel = dialog.window!!.decorView
        layout(panel)
        val field = checkNotNull(find(panel, EditText::class.java))
        measure("edits", iteration) {
            repeat(3) {
                for (term in queries) {
                    field.setText(term)
                    layout(panel)
                }
            }
        }
        dialog.dismiss()
        measure("overview", iteration) {
            repeat(6) {
                host.showTabs()
                layout(content)
                check(find(content, GridView::class.java)!!.childCount > 0)
                host.hideTabs()
            }
        }
        host.showTabs()
        layout(content)
        val grid = checkNotNull(find(content, GridView::class.java))
        measure("scroll", iteration) {
            repeat(20) { i ->
                grid.setSelection(if (i % 2 == 0) 32 else 0)
                layout(content)
                check(grid.firstVisiblePosition == if (i % 2 == 0) 32 else 0)
            }
        }
        host.hideTabs()
    }

    private fun <T : View> find(view: View, type: Class<T>): T? {
        if (type.isInstance(view)) return type.cast(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            find(view.getChildAt(index), type)?.let { return it }
        }
        return null
    }

    private fun allocated() = Debug.getRuntimeStat("art.gc.bytes-allocated")!!.toLong()
    companion object { @Volatile var writtenBytes = 0L }

    private fun measure(name: String, iteration: Int, block: () -> Unit) {
        val bytes = allocated()
        val disk = writtenBytes
        val cpu = Debug.threadCpuTimeNanos()
        val start = SystemClock.elapsedRealtimeNanos()
        block()
        val elapsed = SystemClock.elapsedRealtimeNanos() - start
        val mainCpu = Debug.threadCpuTimeNanos() - cpu
        val delta = allocated() - bytes
        results.putString("$name$iteration", "$elapsed,$mainCpu,$delta,${writtenBytes - disk}")
    }
}
