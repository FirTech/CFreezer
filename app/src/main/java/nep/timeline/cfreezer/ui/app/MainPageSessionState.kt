package nep.timeline.cfreezer.ui.app

object MainPageSessionState {
    private const val MainPage = 0
    private var lastSelectedPage = MainPage

    @JvmStatic
    fun resolveInitialPage(pageCount: Int): Int {
        if (pageCount <= 0) return MainPage
        return lastSelectedPage.coerceIn(MainPage, pageCount - 1)
    }

    @JvmStatic
    fun recordSelectedPage(page: Int, pageCount: Int) {
        if (pageCount <= 0) {
            lastSelectedPage = MainPage
            return
        }
        lastSelectedPage = page.coerceIn(MainPage, pageCount - 1)
    }

    @JvmStatic
    fun resetForTest() {
        lastSelectedPage = MainPage
    }
}
