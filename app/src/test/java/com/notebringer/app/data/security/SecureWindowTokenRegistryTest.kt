package com.notebringer.app.data.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureWindowTokenRegistryTest {

    @Test
    fun `releasing first locked route token keeps window secured while nested locked route stays active`() {
        val registry = SecureWindowTokenRegistry<String>()

        registry.acquire("win_main", "route_a")
        assertTrue(registry.isSecured("win_main"))

        registry.acquire("win_main", "route_b")
        assertTrue(registry.isSecured("win_main"))

        // Route A finishes navigation transition after Route B entered
        val clearedAfterA = registry.release("win_main", "route_a")
        assertFalse(clearedAfterA)
        assertTrue(registry.isSecured("win_main"))

        val clearedAfterB = registry.release("win_main", "route_b")
        assertTrue(clearedAfterB)
        assertFalse(registry.isSecured("win_main"))
    }
}
