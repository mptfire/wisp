package com.wisp.app

import com.wisp.app.ui.component.BottomTab

sealed class HomeTabAction {
    data object ScrollFeedToTop : HomeTabAction()
    data object PopToFeedAndScrollToTop : HomeTabAction()
    data class RestoreHomeThread(val threadRoute: String) : HomeTabAction()
    data object ReturnToFeed : HomeTabAction()
}

object HomeTabNavigation {
    fun tabForRoute(route: String?): BottomTab? = when (route) {
        Routes.FEED -> BottomTab.HOME
        Routes.LIVE_STREAMS -> BottomTab.LIVE_STREAMS
        Routes.WALLET -> BottomTab.WALLET
        Routes.DM_LIST -> BottomTab.MESSAGES
        Routes.NOTIFICATIONS -> BottomTab.NOTIFICATIONS
        else -> null
    }

    fun resolveHomePress(
        currentRoute: String?,
        activeTab: BottomTab,
        savedHomeThreadRoute: String?
    ): HomeTabAction {
        if (currentRoute == Routes.FEED) {
            return HomeTabAction.ScrollFeedToTop
        }
        return HomeTabAction.PopToFeedAndScrollToTop
    }
}
