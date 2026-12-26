package tv.darshini.app.ui.screens.vod

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The category open on the Movies and Series tabs, kept outside the tab's ViewModel. When the tab's screen
 * is rebuilt while a title page is open (for example after playing in an external player), the new
 * ViewModel reopens the category, so Back from the title page lands in it instead of the tab's top level.
 */
@Singleton
class VodCategoryMemory @Inject constructor() {
    private val openCategories = ConcurrentHashMap<String, String>()
    private val focusedTitles = ConcurrentHashMap<String, Long>()

    fun get(tab: String): String? = openCategories[tab]

    fun set(tab: String, categoryName: String?) {
        if (categoryName == null) openCategories.remove(tab) else openCategories[tab] = categoryName
    }

    /** The title last focused on the tab, so focus returns to it in the reopened category. */
    fun getFocused(tab: String): Long? = focusedTitles[tab]

    fun setFocused(tab: String, titleId: Long) {
        focusedTitles[tab] = titleId
    }

    companion object {
        const val MOVIES = "movies"
        const val SERIES = "series"
    }
}
