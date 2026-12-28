package com.wisp.app.repo.scruple

internal class WalletClosing {
    private var closing = 0
    private var deleting = 0

    val isClosing: Boolean @Synchronized get() = closing > 0
    val isDeleting: Boolean @Synchronized get() = deleting > 0

    @Synchronized
    fun begin(delete: Boolean) {
        closing++
        if (delete) deleting++
    }

    @Synchronized
    fun finish(delete: Boolean) {
        closing--
        if (delete) deleting--
    }
}
