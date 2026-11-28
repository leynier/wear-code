package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One option a model accepts (`ProviderOptionDescriptor`): reasoning effort, fast mode, context window… */
sealed interface OptionDescriptor {
    val id: String
    val label: String

    data class Select(
        override val id: String,
        override val label: String,
        val choices: List<Choice>,
        val currentValue: String?,
        val isReasoning: Boolean,
    ) : OptionDescriptor {
        data class Choice(val id: String, val label: String, val isDefault: Boolean)

        val defaultValue: String? get() = currentValue ?: choices.firstOrNull { it.isDefault }?.id ?: choices.firstOrNull()?.id
    }

    data class Toggle(override val id: String, override val label: String, val currentValue: Boolean?) : OptionDescriptor
}

data class ModelOption(val slug: String, val name: String, val shortName: String?, val isDefault: Boolean, val descriptors: List<OptionDescriptor>)

data class ProviderOption(
    val instanceId: String,
    val driver: String,
    val displayName: String,
    val models: List<ModelOption>,
    /** Null when the provider accepts every runtime mode. */
    val supportedRuntimeModes: List<String>?,
) {
    fun model(slug: String?): ModelOption? = models.firstOrNull { it.slug == slug }
}

/** A `ModelSelection`: instance, model and the `{id, value}` options. */
data class ModelChoice(val instanceId: String, val model: String, val options: Map<String, JsonPrimitive> = emptyMap()) {
    fun toJson(): JsonObject = buildJsonObject {
        put("instanceId", instanceId)
        put("model", model)
        if (options.isNotEmpty()) put("options", buildJsonArray {
            for ((id, value) in options) add(buildJsonObject { put("id", id); put("value", value) })
        })
    }

    companion object {
        /** Reads the wire form and the legacy one (`provider`, options as an object). */
        fun parse(element: JsonElement?): ModelChoice? {
            val obj = element as? JsonObject ?: return null
            val instance = obj.str("instanceId") ?: obj.str("provider") ?: return null
            val model = obj.str("model") ?: return null
            val options = when (val raw = obj["options"]) {
                is JsonArray -> raw.objects().mapNotNull { o -> o.str("id")?.let { id -> (o["value"] as? JsonPrimitive)?.let { id to it } } }.toMap()
                is JsonObject -> raw.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it } }.toMap()
                else -> emptyMap()
            }
            return ModelChoice(instance, model, options)
        }
    }
}

object ModelCatalog {
    private val DriverNames = mapOf(
        "codex" to "Codex", "claudeAgent" to "Claude", "cursor" to "Cursor", "opencode" to "OpenCode",
        "grok" to "Grok", "antigravity" to "Antigravity", "kiro" to "Kiro", "pi" to "Pi",
    )

    /**
     * Providers the user can start work with, as mobile's `buildModelOptions`: installed, not
     * signed out, enabled (for the project when it overrides that), with their visible models.
     */
    fun providers(config: JsonObject?, projectId: String? = null): List<ProviderOption> {
        val list = config?.arr("providers")?.objects().orEmpty()
        val settings = config?.obj("settings")
        return list.mapNotNull { p ->
            val instanceId = p.str("instanceId") ?: return@mapNotNull null
            if (p.bool("enabled") == false || p.bool("installed") == false) return@mapNotNull null
            if (p.obj("auth")?.str("status") == "unauthenticated") return@mapNotNull null
            if (p.str("availability") == "unavailable") return@mapNotNull null
            if (!enabledFor(settings, projectId, instanceId)) return@mapNotNull null
            val prefs = settings?.obj("providerModelPreferences")?.obj(instanceId)
            val hidden = prefs?.arr("hiddenModels")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()
            val order = prefs?.arr("modelOrder")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            val models = p.arr("models")?.objects().orEmpty()
                .filter { it.bool("isLegacy") != true }
                .filter { it.bool("isCustom") == true || it.str("slug") !in hidden }
                .mapNotNull(::model)
                .sortedBy { order.indexOf(it.slug).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            if (models.isEmpty()) return@mapNotNull null
            val driver = p.str("driver").orEmpty()
            ProviderOption(
                instanceId = instanceId,
                driver = driver,
                displayName = p.str("displayName")?.takeIf { it.isNotBlank() } ?: DriverNames[driver] ?: instanceId,
                models = models,
                supportedRuntimeModes = p.arr("supportedRuntimeModes")?.mapNotNull { (it as? JsonPrimitive)?.content },
            )
        }
    }

    private fun enabledFor(settings: JsonObject?, projectId: String?, instanceId: String): Boolean {
        projectId?.let { settings?.obj("projectSettingsOverrides")?.obj(it)?.obj("providerInstances")?.obj(instanceId)?.bool("enabled") }?.let { return it }
        return settings?.obj("providerInstances")?.obj(instanceId)?.bool("enabled") ?: true
    }

    private fun model(json: JsonObject): ModelOption? {
        val slug = json.str("slug") ?: return null
        val descriptors = json.obj("capabilities")?.arr("optionDescriptors")?.objects().orEmpty().mapNotNull(::descriptor)
        return ModelOption(slug, json.str("name") ?: slug, json.str("shortName"), json.bool("isDefault") == true, descriptors)
    }

    private fun descriptor(json: JsonObject): OptionDescriptor? {
        val id = json.str("id") ?: return null
        val label = json.str("label") ?: id
        return when (json.str("type")) {
            "select" -> {
                // Prompt-injected values (Ultrathink) are typed into the message, not picked.
                val injected = json.arr("promptInjectedValues")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()
                val choices = json.arr("options")?.objects().orEmpty().mapNotNull { c ->
                    val cid = c.str("id") ?: return@mapNotNull null
                    if (cid in injected) null else OptionDescriptor.Select.Choice(cid, c.str("label") ?: cid, c.bool("isDefault") == true)
                }
                if (choices.isEmpty()) return null
                val reasoning = json.str("role") == "reasoning" || id in ReasoningIds
                OptionDescriptor.Select(id, label, choices, json.str("currentValue"), reasoning)
            }
            "boolean" -> OptionDescriptor.Toggle(id, label, (json["currentValue"] as? JsonPrimitive)?.booleanOrNull)
            else -> null
        }
    }

    private val ReasoningIds = setOf("reasoningEffort", "effort", "reasoning", "variant", "thought_level")

    fun value(choice: ModelChoice, descriptor: OptionDescriptor): JsonPrimitive? = choice.options[descriptor.id] ?: when (descriptor) {
        is OptionDescriptor.Select -> descriptor.defaultValue?.let(::JsonPrimitive)
        is OptionDescriptor.Toggle -> descriptor.currentValue?.let(::JsonPrimitive) ?: JsonPrimitive(false)
    }

    /** Sets one option and spells out every other option's current value, as mobile's picker sends. */
    fun withOption(choice: ModelChoice, model: ModelOption?, id: String, value: JsonPrimitive): ModelChoice {
        val full = model?.descriptors.orEmpty().mapNotNull { d -> value(choice, d)?.let { d.id to it } }.toMap()
        return choice.copy(options = full + choice.options + (id to value))
    }

    /** A new model starts from its own defaults; the previous model's options do not carry over. */
    fun pick(provider: ProviderOption, model: ModelOption): ModelChoice = ModelChoice(provider.instanceId, model.slug)

    /** Fast mode is opt-in: say `false` when the model has the switch and nothing chose it. */
    fun forSend(choice: ModelChoice, model: ModelOption?): ModelChoice {
        val fast = model?.descriptors?.firstOrNull { it is OptionDescriptor.Toggle && it.id == "fastMode" } ?: return choice
        return if (fast.id in choice.options) choice else choice.copy(options = choice.options + (fast.id to JsonPrimitive(false)))
    }

    /** The provider's default model when the selection's model is gone. */
    fun resolve(choice: ModelChoice?, providers: List<ProviderOption>): Pair<ProviderOption, ModelOption>? {
        if (choice != null) {
            val provider = providers.firstOrNull { it.instanceId == choice.instanceId }
            val model = provider?.model(choice.model)
            if (provider != null && model != null) return provider to model
        }
        val provider = providers.firstOrNull { it.models.any { m -> m.isDefault } } ?: providers.firstOrNull() ?: return null
        return provider to (provider.models.firstOrNull { it.isDefault } ?: provider.models.first())
    }

    /** "GPT-5.5 · High · Fast" for chips and buttons. */
    fun label(choice: ModelChoice?, providers: List<ProviderOption>): String {
        choice ?: return "—"
        val provider = providers.firstOrNull { it.instanceId == choice.instanceId }
        val model = provider?.model(choice.model)
        val name = model?.shortName ?: model?.name ?: choice.model
        val traits = model?.descriptors.orEmpty().mapNotNull { d ->
            when (d) {
                is OptionDescriptor.Select -> if (!d.isReasoning) null else value(choice, d)?.content?.let { v -> d.choices.firstOrNull { it.id == v }?.label ?: v }
                is OptionDescriptor.Toggle -> if (d.id == "fastMode" && value(choice, d)?.booleanOrNull == true) d.label else null
            }
        }
        return (listOf(name) + traits).joinToString(" · ")
    }
}

/** `threadSupportsProviderHandoff` in client-runtime: may this thread move to another provider instance? */
object Handoff {
    private val ActiveRunStatuses = setOf("preparing", "starting", "running", "waiting")

    fun supported(projection: JsonObject): Boolean {
        val thread = projection.obj("thread") ?: return false
        val runs = projection.arr("runs")?.objects().orEmpty()
        val providerThreads = projection.arr("providerThreads")?.objects().orEmpty()
        val sessions = projection.arr("providerSessions")?.objects().orEmpty()
        val activeRun = runs.lastOrNull { it.str("status") in ActiveRunStatuses }
        val session = session(projection)
        if (session != null) return session.obj("capabilities")?.obj("sessions")?.bool("supportsProviderSwitchingViaHandoff") == true
        if (activeRun != null) return false
        if (thread.str("historyOrigin") == "v1_import" || runs.isEmpty()) return true
        val instance = ModelChoice.parse(thread["modelSelection"])?.instanceId
        return providerThreads.any {
            it.str("id") == thread.str("activeProviderThreadId") && it.str("appThreadId") == thread.str("id") && it.str("providerInstanceId") == instance
        }
    }

    /** `resolveThreadProviderSession`: the session of the active run's provider thread, else the latest live one. */
    fun session(projection: JsonObject): JsonObject? {
        val thread = projection.obj("thread") ?: return null
        val runs = projection.arr("runs")?.objects().orEmpty()
        val providerThreads = projection.arr("providerThreads")?.objects().orEmpty()
        val sessions = projection.arr("providerSessions")?.objects().orEmpty()
        val activeRun = runs.lastOrNull { it.str("status") in ActiveRunStatuses }
        return run {
            val providerThreadId = activeRun?.str("providerThreadId") ?: thread.str("activeProviderThreadId")
            val attached = providerThreadId?.let { id -> providerThreads.firstOrNull { it.str("id") == id } }
                ?: providerThreads.firstOrNull { it.str("appThreadId") == thread.str("id") && it.str("providerSessionId") != null }
            val sessionId = attached?.str("providerSessionId")
            if (sessionId != null) sessions.firstOrNull { it.str("id") == sessionId }
            else sessions.lastOrNull { it.str("status") != "stopped" && it.str("status") != "error" }
        }
    }
}
