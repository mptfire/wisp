package com.wisp.app

import com.wisp.app.ui.component.BottomTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeTabNavigationTest {

    @Test
    fun `tabForRoute maps top-level routes and returns null for nested routes`() {
        assertEquals(BottomTab.HOME, HomeTabNavigation.tabForRoute(Routes.FEED))
        assertEquals(BottomTab.LIVE_STREAMS, HomeTabNavigation.tabForRoute(Routes.LIVE_STREAMS))
        assertEquals(BottomTab.WALLET, HomeTabNavigation.tabForRoute(Routes.WALLET))
        assertEquals(BottomTab.MESSAGES, HomeTabNavigation.tabForRoute(Routes.DM_LIST))
        assertEquals(BottomTab.NOTIFICATIONS, HomeTabNavigation.tabForRoute(Routes.NOTIFICATIONS))

        assertNull(HomeTabNavigation.tabForRoute(Routes.THREAD))
        assertNull(HomeTabNavigation.tabForRoute(Routes.USER_PROFILE))
        assertNull(HomeTabNavigation.tabForRoute(Routes.SEARCH))
        assertNull(HomeTabNavigation.tabForRoute(null))
    }

    @Test
    fun `resolveHomePress scrolls feed to top when already on feed`() {
        assertEquals(
            HomeTabAction.ScrollFeedToTop,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.FEED,
                activeTab = BottomTab.HOME,
                savedHomeThreadRoute = null
            )
        )
        assertEquals(
            HomeTabAction.ScrollFeedToTop,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.FEED,
                activeTab = BottomTab.NOTIFICATIONS,
                savedHomeThreadRoute = "thread/abc"
            )
        )
    }

    @Test
    fun `resolveHomePress on any non-feed screen always pops back to home feed`() {
        val routes = listOf(
            Routes.WALLET,
            Routes.USER_PROFILE,
            Routes.DM_LIST,
            Routes.NOTIFICATIONS,
            Routes.SEARCH,
            Routes.LIVE_STREAMS,
            Routes.THREAD,
            null
        )
        val tabs = listOf(
            BottomTab.HOME,
            BottomTab.PROFILE,
            BottomTab.WALLET,
            BottomTab.MESSAGES,
            BottomTab.NOTIFICATIONS,
            BottomTab.LIVE_STREAMS
        )
        for (route in routes) {
            for (tab in tabs) {
                assertEquals(
                    HomeTabAction.PopToFeedAndScrollToTop,
                    HomeTabNavigation.resolveHomePress(
                        currentRoute = route,
                        activeTab = tab,
                        savedHomeThreadRoute = "thread/abc"
                    )
                )
            }
        }
    }
}
