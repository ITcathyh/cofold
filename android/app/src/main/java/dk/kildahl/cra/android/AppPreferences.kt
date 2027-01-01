package dk.kildahl.cra.android

import android.content.Context

class AppPreferences(context: Context) {
    private val values = context.getSharedPreferences("cofold-settings", Context.MODE_PRIVATE)

    var searchEngine: SearchEngine
        get() = SearchEngine.saved(values.getString("searchEngine", null)) ?: SearchEngine.DuckDuckGo
        set(value) = values.edit().putString("searchEngine", value.name).apply()

    var lookupEngine: SearchEngine?
        get() = SearchEngine.saved(values.getString("lookupEngine", null))
        set(value) = values.edit().putString("lookupEngine", value?.name).apply()

    var darkAppearance: Boolean
        get() = values.getBoolean("darkAppearance", false)
        set(value) = values.edit().putBoolean("darkAppearance", value).apply()

    var blockingEnabled: Boolean
        get() = values.getBoolean("blockingEnabled", true)
        set(value) = values.edit().putBoolean("blockingEnabled", value).apply()

    var desktopSite: Boolean
        get() = values.getBoolean("desktopSite", false)
        set(value) = values.edit().putBoolean("desktopSite", value).apply()

    var addressBarAtBottom: Boolean
        get() = values.getBoolean("addressBarAtBottom", true)
        set(value) = values.edit().putBoolean("addressBarAtBottom", value).apply()

    var compactToolbar: Boolean
        get() = values.getBoolean("compactToolbar", false)
        set(value) = values.edit().putBoolean("compactToolbar", value).apply()

    var privateTabsLocked: Boolean
        get() = values.getBoolean("privateTabsLocked", false)
        set(value) = values.edit().putBoolean("privateTabsLocked", value).apply()
}
