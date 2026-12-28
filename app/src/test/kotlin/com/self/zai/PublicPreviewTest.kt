package com.self.zai

import com.self.zai.model.*
import com.self.zai.pi.PiBridgeCodec
import com.self.zai.phone.OemSupport
import com.self.zai.data.ModelDiscoveryClient
import org.junit.Assert.*
import org.junit.Test

class PublicPreviewTest {
    @Test fun quietByDefault() {
        val settings = AppSettings()
        assertTrue(settings.confirmSensitiveActions)
        assertFalse(settings.autoRestoreAccessibility)
        assertFalse(settings.assistantAutoListen)
        assertFalse(settings.alwaysOpenVivoJumps)
        assertFalse(settings.assistantAttachScreenDefault)
        assertTrue(settings.customProviders.isEmpty())
        assertTrue(settings.githubUpdateRepo.isBlank())
        assertFalse(CustomModelEntry("demo").priorityRequested)
        assertFalse(CustomModelEntry("demo").supportsImages)
    }
    @Test fun genericProfilesDoNotCrossProtocols() {
        val model = CustomModelEntry("demo-model", contextWindow=96000, reasoning=true,
            efforts=listOf("low","high"), api="openai-responses", priorityRequested=true)
        val all = listOf(model, model.copy(api="openai-completions"), model.copy(api="anthropic-messages"),
            model.copy(priorityRequested=false))
        val cfg = CustomProviderConfig("demo", "Demo", "https://example.org/v1", all)
        val json = PiBridgeCodec.encodeCustomProviders(listOf(cfg)).getJSONObject(0).getJSONArray("models")
        for (i in 0..3) assertEquals(i == 0, json.getJSONObject(i).getBoolean("priorityRequested"))
        assertEquals(96000, json.getJSONObject(0).getInt("contextWindow"))
        assertEquals("low", json.getJSONObject(0).getJSONArray("efforts").getString(0))
    }
    @Test fun brands() {
        assertTrue(OemSupport.matches("iQOO", "other"))
        assertTrue(OemSupport.matches(null, "VIVO"))
        assertFalse(OemSupport.matches("Xiaomi", "Xiaomi"))
        assertFalse(OemSupport.matches("vivo-like", "other"))
        assertFalse(OemSupport.matches(null,null))
    }
    @Test fun secureEndpoints() {
        for (s in listOf("https://example.org/api/v1","http://127.0.0.1:11434/v1","http://localhost:8000"))
            assertTrue(s, ModelDiscoveryClient.allowedProviderUrl(s))
        for (s in listOf("http://example.org","http://localhost.example.org","https://u:p@example.org",
            "https://example.org?key=x", "https://example.org/#fragment","file:///storage", "https://"))
            assertFalse(s,ModelDiscoveryClient.allowedProviderUrl(s))
    }
}
