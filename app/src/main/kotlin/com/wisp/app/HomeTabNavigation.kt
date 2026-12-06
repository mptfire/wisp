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
        // Pressing Home from any nested screen (thread, profile, live stream, etc.) always
        // pops back to the feed root and scrolls to top rather than bouncing back into a thread.
        if (currentRoute != null && tabForRoute(currentRoute) == null) {
            return HomeTabAction.PopToFeedAndScrollToTop
        }
        if (activeTab != BottomTab.HOME) {
            return if (!savedHomeThreadRoute.isNullOrBlank()) {
                HomeTabAction.RestoreHomeThread(savedHomeThreadRoute)
            } else {
                HomeTabAction.ReturnToFeed
            }
        }
        return HomeTabAction.PopToFeedAndScrollToTop
    }
}
