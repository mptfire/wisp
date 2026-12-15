package com.wisp.app.relay

enum class AuthChallengeDecision {
    IGNORE,
    AUTO_AUTH,
    PROMPT,
    SUPPRESS_PAYWALL,
}

object RelayAuthPolicy {
    fun decideAuthChallengeAction(
        trusted: Boolean,
        relayAuthConfigured: Boolean,
        userApproved: Boolean,
        needsApproval: Boolean,
        paymentRequired: Boolean,
        userDenied: Boolean = false,
    ): AuthChallengeDecision {
        if (trusted) {
            return if (relayAuthConfigured) AuthChallengeDecision.AUTO_AUTH else AuthChallengeDecision.IGNORE
        }
        if (!needsApproval) return AuthChallengeDecision.IGNORE
        if (userApproved) return AuthChallengeDecision.AUTO_AUTH
        if (userDenied) return AuthChallengeDecision.IGNORE
        if (paymentRequired) return AuthChallengeDecision.SUPPRESS_PAYWALL
        return AuthChallengeDecision.PROMPT
    }
}
