package com.antigravity.control

import com.antigravity.control.data.models.ModelCatalogManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {

    @Test
    fun parsesOfficialAntigravityModelsDocsIncludingFutureModels() {
        val sampleDocs = """
            | Model | Free & Google AI Plus | Google AI Pro | Google AI Ultra | Enterprise |
            | --- | --- | --- | --- | --- |
            | ![](x)[Gemini Neon](/blog/neon) | ❌ | ✅ | ✅ | ✅ |
            | ![](x)[Gemini Helium](/blog/helium) | ✅ | ✅ | ✅ | ✅ |
            | ![](x)[Gemini Nova 5](/blog/nova) | ❌ | ✅ | ✅ | ✅ |
            | ![](x)[Gemini Argon](/blog/argon) | ❌ | ❌ | ❌ | ✅ |
        """.trimIndent()

        val parsed = ModelCatalogManager.parseOfficialDocsMarkdown(sampleDocs, "gemini-nova-5")
        assertTrue(parsed.any { it.displayName == "Gemini Neon" && it.supportedEfforts.contains("xhigh") })
        assertTrue(parsed.any { it.displayName == "Gemini Helium" })
        assertTrue(parsed.any { it.displayName == "Gemini Nova 5" && it.isNew })
        assertTrue(parsed.none { it.displayName == "Gemini Argon" })
    }

    @Test
    fun selectsNewestLivePublicGeminiApiModelAutomatically() {
        val liveApi = listOf(
            "gemini-2.0-flash",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-3.5-pro",
            "gemini-3.5-flash"
        )
        assertEquals("gemini-3.5-pro", ModelCatalogManager.pickBestLiveApiModel(liveApi, "pro"))
        assertEquals("gemini-3.5-flash", ModelCatalogManager.pickBestLiveApiModel(liveApi, "flash"))
    }

    @Test
    fun buildsFallbackChainFromProToFlashOnFreeTier429() {
        val liveApi = listOf(
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash"
        )
        val chain = ModelCatalogManager.buildCloudApiFallbackChain("gemini-2.5-pro", liveApi)
        assertEquals("gemini-2.5-pro", chain[0])
        assertEquals("gemini-2.5-flash", chain[1])
        assertTrue(chain.contains("gemini-2.5-flash-lite"))
        assertTrue(chain.contains("gemini-2.0-flash"))
        assertEquals(chain.distinct().size, chain.size)
    }
}
