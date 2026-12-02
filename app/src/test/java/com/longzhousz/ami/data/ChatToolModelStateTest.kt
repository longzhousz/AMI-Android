package com.longzhousz.ami.data

import com.longzhousz.ami.core.ModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatToolModelStateTest {
    @Test fun anUnconfiguredModelUsesItsProviderCapabilityIncludingManualDeployments() {
        val textOnly = setOf(ModelProvider.BAICHUAN, ModelProvider.MODELBEST, ModelProvider.SENSENOVA, ModelProvider.ZHINAO)
        for (provider in ModelProvider.entries) {
            val id = if (provider == ModelProvider.KUAISHOU) "ep-user-deployment" else "owner/Custom.Model-001"
            val state = TranslationModelState(emptyList(), provider.defaultModel, provider = provider, chatModel = id)
            assertEquals(provider.displayName, provider !in textOnly, state.allowsChatTools())
            assertFalse(state.allowsChatTools(""))
        }
    }
}
