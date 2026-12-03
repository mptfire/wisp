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
        Routes.WALLET -> BottomTab.WALLET
        Routes.SEARCH -> BottomTab.SEARCH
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
