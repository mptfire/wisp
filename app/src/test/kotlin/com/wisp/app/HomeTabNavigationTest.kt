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
    fun `resolveHomePress on another top-level tab with saved thread restores last viewed thread first`() {
        for (tab in listOf(BottomTab.NOTIFICATIONS, BottomTab.LIVE_STREAMS, BottomTab.WALLET, BottomTab.MESSAGES)) {
            assertEquals(
                HomeTabAction.RestoreHomeThread("thread/abc"),
                HomeTabNavigation.resolveHomePress(
                    currentRoute = tab.route,
                    activeTab = tab,
                    savedHomeThreadRoute = "thread/abc"
                )
            )
        }
    }

    @Test
    fun `resolveHomePress on restored home thread pops back to feed and scrolls to top`() {
        assertEquals(
            HomeTabAction.PopToFeedAndScrollToTop,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.THREAD,
                activeTab = BottomTab.HOME,
                savedHomeThreadRoute = "thread/abc"
            )
        )
    }

    @Test
    fun `resolveHomePress on another tab without saved thread returns to feed`() {
        assertEquals(
            HomeTabAction.ReturnToFeed,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.NOTIFICATIONS,
                activeTab = BottomTab.NOTIFICATIONS,
                savedHomeThreadRoute = null
            )
        )
        assertEquals(
            HomeTabAction.ReturnToFeed,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.NOTIFICATIONS,
                activeTab = BottomTab.NOTIFICATIONS,
                savedHomeThreadRoute = "   "
            )
        )
    }

    @Test
    fun `resolveHomePress on nested routes always pops back to feed and scrolls to top`() {
        assertEquals(
            HomeTabAction.PopToFeedAndScrollToTop,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.THREAD,
                activeTab = BottomTab.NOTIFICATIONS,
                savedHomeThreadRoute = "thread/abc"
            )
        )
        assertEquals(
            HomeTabAction.PopToFeedAndScrollToTop,
            HomeTabNavigation.resolveHomePress(
                currentRoute = Routes.THREAD,
                activeTab = BottomTab.NOTIFICATIONS,
                savedHomeThreadRoute = null
            )
        )
    }

    @Test
    fun `resolveHomePress on nested home routes pops to feed and scrolls to top`() {
        for (route in listOf(Routes.THREAD, Routes.USER_PROFILE, Routes.SEARCH)) {
            assertEquals(
                HomeTabAction.PopToFeedAndScrollToTop,
                HomeTabNavigation.resolveHomePress(
                    currentRoute = route,
                    activeTab = BottomTab.HOME,
                    savedHomeThreadRoute = null
                )
            )
        }
    }
}
