package com.personal.gyeongjobi.service

import org.junit.Assert.*
import org.junit.Test

class ListenerReconnectRulesTest {
    @Test fun bootsWhenPreviouslyAuthorizedAndNotConnected() =
        assertTrue(ListenerReconnectRules.shouldRequest(true, false, null, 5))
    @Test fun refusesWithoutAndroidApproval() =
        assertFalse(ListenerReconnectRules.shouldRequest(false, false, null, 5))
    @Test fun doesNotRestartAnEstablishedConnection() =
        assertFalse(ListenerReconnectRules.shouldRequest(true, true, null, 5))
    @Test fun duplicateAndLaterRequestsAreThrottled() {
        assertFalse(ListenerReconnectRules.shouldRequest(true, false, 1_000, 15_999))
        assertTrue(ListenerReconnectRules.shouldRequest(true, false, 1_000, 16_000))
    }
}
