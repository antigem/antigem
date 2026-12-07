package ai.antigem.ui.dot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ways into the Dot page from elsewhere (a chat header, the pet, notifications, Jarvis). */
object DotNav {
    private val _pageWanted = MutableStateFlow(false)
    val pageWanted: StateFlow<Boolean> = _pageWanted.asStateFlow()

    /** The tab to land on: 0 profile, 1 responsibilities, 2 activity (null = keep current). */
    private val _tab = MutableStateFlow<Int?>(null)
    val tab: StateFlow<Int?> = _tab.asStateFlow()

    fun open(tab: Int? = null) {
        _tab.value = tab
        _pageWanted.value = true
    }

    fun pageShown() {
        _pageWanted.value = false
        _tab.value = null
    }
}