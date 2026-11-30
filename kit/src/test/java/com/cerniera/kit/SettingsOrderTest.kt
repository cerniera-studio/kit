package com.cerniera.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsOrderTest {
    @Test fun fullOrderPasses() = assertTrue(SettingsOrder.inOrder(Tier.entries.toList()))

    @Test fun repeatsAndGapsPass() =
        assertTrue(SettingsOrder.inOrder(listOf(Tier.ACCESS, Tier.APP, Tier.APP, Tier.LOOK, Tier.NOTES)))

    @Test fun lookBeforeAppFails() = assertFalse(SettingsOrder.inOrder(listOf(Tier.ACCESS, Tier.LOOK, Tier.APP)))

    @Test fun namesTheStepBack() = assertEquals(
        "Weather (APP) after Corners (LOOK)",
        SettingsOrder.firstStepBack(listOf("Access" to Tier.ACCESS, "Corners" to Tier.LOOK, "Weather" to Tier.APP)),
    )

    @Test fun nothingToNameWhenInOrder() =
        assertNull(SettingsOrder.firstStepBack(listOf("Access" to Tier.ACCESS, "Finish" to Tier.LOOK)))

    @Test fun lookCanLead() = assertTrue(
        SettingsOrder.inOrder(listOf(Tier.ACCESS, Tier.LOOK, Tier.APP, Tier.FAMILY, Tier.TECHNICAL, Tier.NOTES), lead = Tier.LOOK),
    )

    @Test fun leadStillKeepsAccessFirst() =
        assertFalse(SettingsOrder.inOrder(listOf(Tier.LOOK, Tier.ACCESS), lead = Tier.LOOK))

    @Test fun withoutALeadLookStaysBelow() =
        assertFalse(SettingsOrder.inOrder(listOf(Tier.LOOK, Tier.APP)))

    @Test fun technicalCannotLead() = assertEquals(Tier.entries.toList(), SettingsOrder.order(Tier.TECHNICAL))
}
