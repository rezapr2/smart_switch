package com.goldatlas.smartswitch.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTest {
    private val home = Home(
        controllers = listOf(
            Controller("a", "Hall", "192.168.1.40", 4, chipId = 11),
            Controller("b", "Kitchen", "192.168.1.41", 4, chipId = 22),
            Controller("c", "Old", "192.168.1.42", 8),
        ),
    )

    @Test
    fun controllersMoveByChipId() {
        val moved = home.withAddresses(mapOf(11L to "192.168.1.41", 22L to "192.168.1.40", 33L to "192.168.1.9"))
        assertEquals(listOf("192.168.1.41", "192.168.1.40", "192.168.1.42"), moved.controllers.map { it.address })
    }

    @Test
    fun chipIdIsLearnt() {
        assertEquals(listOf(11L, 22L, 33L), home.withChipId("c", 33).controllers.map { it.chipId })
    }
}
