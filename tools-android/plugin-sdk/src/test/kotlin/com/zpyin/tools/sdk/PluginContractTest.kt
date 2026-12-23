package com.zpyin.tools.sdk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginContractTest {
    @Test
    fun idPatternAcceptsSafeIds() {
        listOf("a", "sample", "rv-reducer", "word_trainer", "01-tool_v2", "a".repeat(64)).forEach { id ->
            assertTrue("Expected valid ID: $id", PluginContract.ID_PATTERN.matches(id))
        }
    }

    @Test
    fun idPatternRejectsUnsafeOrMalformedIds() {
        listOf(
            "",
            ".",
            "..",
            ".hidden",
            "-leading-dash",
            "_leading_underscore",
            "UpperCase",
            "has space",
            "path/traversal",
            "back\\slash",
            "dot.name",
            "a".repeat(65),
        ).forEach { id ->
            assertFalse("Expected invalid ID: $id", PluginContract.ID_PATTERN.matches(id))
        }
    }

    @Test
    fun apiCompatibilityFollowsSupportedRange() {
        assertFalse(PluginContract.isCompatible(0))
        assertFalse(PluginContract.isCompatible(-1))
        assertTrue(PluginContract.isCompatible(PluginContract.MIN_SUPPORTED_API))
        assertTrue(PluginContract.isCompatible(PluginContract.API_VERSION))
        assertFalse(PluginContract.isCompatible(PluginContract.API_VERSION + 1))
    }
}
