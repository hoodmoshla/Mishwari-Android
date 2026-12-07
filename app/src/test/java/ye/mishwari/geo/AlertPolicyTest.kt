package ye.mishwari.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertPolicyTest {
    @Test fun ineligibleEnterDefersInsteadOfDropping() {
        val decision = AlertPolicy.onEnter(
            AlertPolicy.State(),
            nowMillis = 1_000L,
            hasActiveTasks = false,
            notificationsAllowed = true,
        )
        assertFalse(decision.shouldNotify)
        assertTrue(decision.shouldPersist)
        assertTrue(decision.state.inside)
        assertEquals(1_000L, decision.state.deferredAtMillis)
    }

    @Test fun ineligibleEnterDefersWhenNotificationsOff() {
        val decision = AlertPolicy.onEnter(
            AlertPolicy.State(),
            nowMillis = 1_000L,
            hasActiveTasks = true,
            notificationsAllowed = false,
        )
        assertFalse(decision.shouldNotify)
        assertTrue(decision.shouldPersist)
        assertEquals(1_000L, decision.state.deferredAtMillis)
    }

    @Test fun deferredVisitNotifiesWhenEligibleAgain() {
        val deferred = AlertPolicy.State(inside = true, deferredAtMillis = 1_000L)
        val decision = AlertPolicy.onEligibleAgain(deferred, nowMillis = 2_000L)
        assertTrue(decision.shouldNotify)
        assertTrue(decision.shouldPersist)
        assertEquals(0L, decision.state.deferredAtMillis)
        assertEquals(2_000L, decision.state.lastAlertAtMillis)
    }

    @Test fun deferredVisitHonoursCooldown() {
        val deferred = AlertPolicy.State(
            inside = true,
            lastAlertAtMillis = 1_000L,
            deferredAtMillis = 2_000L,
        )
        val decision = AlertPolicy.onEligibleAgain(
            deferred,
            nowMillis = 1_000L + AlertPolicy.MIN_COOLDOWN_MILLIS - 1_000L,
        )
        assertFalse(decision.shouldNotify)
        assertTrue(decision.shouldPersist)
        assertEquals(0L, decision.state.deferredAtMillis)
    }

    @Test fun eligibleAgainWithoutDeferredDoesNothing() {
        val decision = AlertPolicy.onEligibleAgain(AlertPolicy.State(inside = true), nowMillis = 5_000L)
        assertFalse(decision.shouldNotify)
        assertFalse(decision.shouldPersist)
    }

    @Test fun eligibleAgainRequiresStillInside() {
        val deferred = AlertPolicy.State(inside = false, deferredAtMillis = 1_000L)
        val decision = AlertPolicy.onEligibleAgain(deferred, nowMillis = 2_000L)
        assertFalse(decision.shouldNotify)
        assertFalse(decision.shouldPersist)
    }
}
