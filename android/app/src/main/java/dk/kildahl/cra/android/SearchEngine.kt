package dk.kildahl.cra.android

import java.net.URLEncoder

enum class SearchEngine(val label: Int, private val prefix: String) {
    DuckDuckGo(R.string.engine_duckduckgo, "https://duckduckgo.com/?q="),
    Google(R.string.engine_google, "https://www.google.com/search?q="),
    Bing(R.string.engine_bing, "https://www.bing.com/search?q="),
    Baidu(R.string.engine_baidu, "https://www.baidu.com/s?wd=");

    fun search(query: String) = prefix + URLEncoder.encode(query, "UTF-8")

    companion object {
        fun saved(name: String?) = entries.find { it.name == name }
    }
}
