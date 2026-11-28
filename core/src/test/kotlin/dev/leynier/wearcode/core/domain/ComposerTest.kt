package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.auth.Voice
import dev.leynier.wearcode.core.auth.VoiceDestination
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComposerTest {
    private fun json(text: String) = T3Json.parseToJsonElement(text) as JsonObject

    private val config = json(
        """
        {"providers":[
          {"instanceId":"codex","driver":"codex","enabled":true,"installed":true,"status":"ready","auth":{"status":"authenticated"},
           "models":[{"slug":"gpt-5.5","name":"GPT-5.5","isCustom":false,"isDefault":true,"capabilities":{"optionDescriptors":[
             {"id":"reasoningEffort","label":"Reasoning","type":"select","currentValue":"medium","options":[{"id":"low","label":"Low"},{"id":"medium","label":"Medium"},{"id":"high","label":"High"}]},
             {"id":"fastMode","label":"Fast","type":"boolean"}]}},
             {"slug":"old","name":"Old","isCustom":false,"isLegacy":true,"capabilities":null}]},
          {"instanceId":"claudeAgent","driver":"claudeAgent","enabled":true,"installed":true,"status":"ready","auth":{"status":"unauthenticated"},
           "models":[{"slug":"opus","name":"Opus","isCustom":false,"capabilities":null}]},
          {"instanceId":"cursor","driver":"cursor","enabled":true,"installed":true,"status":"ready","auth":{"status":"authenticated"},
           "models":[{"slug":"auto","name":"Auto","isCustom":false,"capabilities":{"optionDescriptors":[
             {"id":"effort","label":"Effort","type":"select","promptInjectedValues":["ultrathink"],"options":[{"id":"default","label":"Default","isDefault":true},{"id":"ultrathink","label":"Ultrathink"}]}]}}]}
        ],
        "settings":{"providerInstances":{"cursor":{"enabled":false}}}}
        """,
    )

    @Test fun listsReadyProvidersOnly() {
        val providers = ModelCatalog.providers(config)
        assertEquals(listOf("codex"), providers.map { it.instanceId })
        assertEquals(listOf("gpt-5.5"), providers.single().models.map { it.slug })
    }

    @Test fun projectOverrideEnablesAProvider() {
        val withOverride = json(
            T3Json.encodeToString(JsonObject.serializer(), config).replace(
                "\"settings\":{",
                "\"settings\":{\"projectSettingsOverrides\":{\"p1\":{\"providerInstances\":{\"cursor\":{\"enabled\":true}}}},",
            ),
        )
        val cursor = ModelCatalog.providers(withOverride, "p1").single { it.instanceId == "cursor" }
        val effort = cursor.models.single().descriptors.single() as OptionDescriptor.Select
        assertEquals(listOf("default"), effort.choices.map { it.id })
    }

    @Test fun optionsSpellOutEveryDescriptor() {
        val provider = ModelCatalog.providers(config).single()
        val model = provider.models.single()
        val choice = ModelCatalog.withOption(ModelCatalog.pick(provider, model), model, "reasoningEffort", JsonPrimitive("high"))
        assertEquals(mapOf("reasoningEffort" to JsonPrimitive("high"), "fastMode" to JsonPrimitive(false)), choice.options)
        assertEquals("GPT-5.5 · High", ModelCatalog.label(choice, listOf(provider)))
    }

    @Test fun fastModeIsSentAsOffWhenUnset() {
        val provider = ModelCatalog.providers(config).single()
        val model = provider.models.single()
        val sent = ModelCatalog.forSend(ModelCatalog.pick(provider, model), model).toJson()
        assertEquals("""{"instanceId":"codex","model":"gpt-5.5","options":[{"id":"fastMode","value":false}]}""", sent.toString())
    }

    @Test fun parsesLegacySelection() {
        val choice = ModelChoice.parse(json("""{"provider":"codex","model":"gpt-5.5","options":{"reasoningEffort":"high"}}"""))!!
        assertEquals(ModelChoice("codex", "gpt-5.5", mapOf("reasoningEffort" to JsonPrimitive("high"))), choice)
    }

    @Test fun unknownModelFallsBackToDefault() {
        val providers = ModelCatalog.providers(config)
        val (provider, model) = ModelCatalog.resolve(ModelChoice("gone", "x"), providers)!!
        assertEquals("codex" to "gpt-5.5", provider.instanceId to model.slug)
    }

    @Test fun handoffRules() {
        assertTrue(Handoff.supported(json("""{"thread":{"id":"t"},"runs":[],"providerThreads":[],"providerSessions":[]}""")))
        val busy = json("""{"thread":{"id":"t"},"runs":[{"status":"running"}],"providerThreads":[],"providerSessions":[]}""")
        assertFalse(Handoff.supported(busy))
        val session = json(
            """{"thread":{"id":"t","activeProviderThreadId":"pt"},"runs":[{"status":"completed"}],
            "providerThreads":[{"id":"pt","appThreadId":"t","providerSessionId":"s"}],
            "providerSessions":[{"id":"s","status":"ready","capabilities":{"sessions":{"supportsProviderSwitchingViaHandoff":true}}}]}""",
        )
        assertTrue(Handoff.supported(session))
    }

    @Test fun voiceBodyIsLengthOptionsAndFloats() {
        val body = Voice.body(shortArrayOf(0, 16384, -32768))
        val buffer = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        val length = buffer.int
        val options = String(body, 4, length)
        assertTrue(options.contains("\"speechLanguage\":\"auto\""))
        buffer.position(4 + length)
        assertEquals(listOf(0f, 0.5f, -1f), List(3) { buffer.float })
        assertEquals(4 + length + 12, body.size)
    }

    @Test fun voicePrefersReadyLocalModel() {
        assertEquals(VoiceDestination.Local, Voice.pick(json("""{"supported":true,"state":"ready"}"""), json("""{"openai":true,"xai":false}""")))
        assertEquals(VoiceDestination.Cloud("openai"), Voice.pick(json("""{"supported":true,"state":"missing-model"}"""), json("""{"openai":true,"xai":false}""")))
        assertNull(Voice.pick(json("""{"supported":false}"""), json("""{"openai":false,"xai":false}""")))
    }
}
