package dev.leynier.wearcode.core.auth

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.domain.ProjectRow
import dev.leynier.wearcode.core.domain.ShellState
import dev.leynier.wearcode.core.domain.ThreadRow
import dev.leynier.wearcode.core.domain.VoiceWords
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceTest {
    private fun JsonObject.obj(key: String) = getValue(key).jsonObject
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun terms(words: kotlinx.serialization.json.JsonElement) = words.jsonArray.map { it.jsonObject.text("term") }

    @Test fun dictionaryKeepsTheFirstHundredUniqueTermsTheServerAccepts() {
        val words = listOf("  wear-code ", "Wear-Code", "", "x".repeat(51), "Café", "Café") + (1..120).map { "term$it" }
        val entries = Voice.customWords(words).jsonArray
        assertEquals(100, entries.size)
        assertEquals(listOf("wear-code", "Café", "term1"), terms(Voice.customWords(words)).take(3))
        assertEquals("term98", terms(Voice.customWords(words)).last())
        assertEquals(0, entries.first().jsonObject.getValue("aliases").jsonArray.size)
    }

    @Test fun transcriptionCarriesTheFieldsWords() {
        val options = Voice.transcriptionOptions(VoiceRequest(VoiceMode.Reply, listOf("t3code", "feat/voice")))
        assertEquals(listOf("t3code", "feat/voice"), terms(options.getValue("speechCustomWords")))
        assertEquals("auto", options.text("speechLanguage"))
        // The body starts with the options' length, then the options themselves.
        val body = Voice.body(ShortArray(0), options)
        val length = java.nio.ByteBuffer.wrap(body, 0, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        assertEquals(options, T3Json.parseToJsonElement(body.decodeToString(4, 4 + length)))
    }

    @Test fun replyTaskAndAnswerKeepTheDefaultCleanup() {
        for (mode in listOf(VoiceMode.Reply, VoiceMode.Task, VoiceMode.Answer)) {
            val prompt = Voice.cleanupRequest("hi", VoiceRequest(mode)).obj("options").obj("speechPostProcessingPrompt")
            assertEquals("default", prompt.text("mode"))
            assertEquals("", prompt.text("customInstructions"))
        }
    }

    @Test fun answerSendsTheQuestionAsTextBeforeTheCursor() {
        val draft = Voice.cleanupRequest("the blue one", VoiceRequest(VoiceMode.Answer, context = "Which theme?")).obj("draft")
        assertEquals("Which theme?", draft.text("text"))
        assertEquals("12", draft.obj("selection").text("start"))
        assertEquals("12", draft.obj("selection").text("end"))
    }

    @Test fun titleAsksForAShortTitleWithoutAFinalPeriod() {
        val prompt = Voice.cleanupRequest("fix the login crash", VoiceRequest(VoiceMode.Title)).obj("options").obj("speechPostProcessingPrompt")
        assertEquals("custom", prompt.text("mode"))
        assertTrue("title" in prompt.text("customInstructions"))
        assertTrue("No final period" in prompt.text("customInstructions"))
    }

    @Test fun searchAsksForJustTheProjectNameAndListsKnownSpellings() {
        val request = VoiceRequest(VoiceMode.Search, listOf("wear-code", "t3code"))
        val body = Voice.cleanupRequest("the wear code project", request)
        val instructions = body.obj("options").obj("speechPostProcessingPrompt").text("customInstructions")
        assertEquals("custom", body.obj("options").obj("speechPostProcessingPrompt").text("mode"))
        assertTrue("Return only that project name" in instructions)
        assertTrue("wear-code, t3code" in instructions)
        assertEquals(listOf("wear-code", "t3code"), terms(body.obj("options").getValue("speechCustomWords")))
        assertEquals("", body.obj("draft").text("text"))
    }

    @Test fun finishingKeepsSearchesBareAndTitlesWithoutAFinalPeriod() {
        assertEquals("wear-code", Voice.finish("“wear-code.”", VoiceMode.Search))
        assertEquals("Ola ola probando", Voice.finish("Ola, ola, probando.", VoiceMode.Search))
        assertEquals("Fix the login crash", Voice.finish("\"Fix the login crash.\"", VoiceMode.Title))
        assertEquals("Ship it.", Voice.finish(" Ship it. ", VoiceMode.Reply))
    }

    @Test fun spokenProjectNamesMatchTheirWrittenSpelling() {
        val project = ProjectRow("p", "wear-code", null, null, null, "")
        assertTrue(dev.leynier.wearcode.core.domain.NewTask.matches(project, "Wear code"))
        assertTrue(dev.leynier.wearcode.core.domain.NewTask.matches(project, "wearcode"))
        assertTrue(!dev.leynier.wearcode.core.domain.NewTask.matches(project, "t3code"))
    }

    @Test fun knownWordsPutTheFieldsProjectFirstThenTheMostRecent() {
        fun thread(id: String, project: String, branch: String?, updatedAt: String) = ThreadRow.parse(
            T3Json.parseToJsonElement(
                """{"id":"$id","projectId":"$project","title":"$id","status":"idle","updatedAt":"$updatedAt"${branch?.let { ""","branch":"$it"""" }.orEmpty()}}""",
            ).jsonObject,
        )!!
        fun project(id: String, title: String) = ProjectRow(id, title, null, null, null, "2026-11-01T00:00:00Z")
        val state = ShellState(
            threads = listOf(
                thread("a", "p1", "feat/old", "2026-11-20T00:00:00Z"),
                thread("b", "p2", "fix/new", "2026-11-27T00:00:00Z"),
                thread("c", "p1", null, "2026-11-28T00:00:00Z"),
                thread("d", "p1", "feat/mid", "2026-11-25T00:00:00Z"),
            ).associateBy { it.id },
            projects = listOf(project("p1", "wear-code"), project("p2", "t3code")).associateBy { it.id },
        )
        assertEquals(listOf("wear-code", "t3code", "fix/new", "feat/mid", "feat/old"), VoiceWords.of(state))
        assertEquals(listOf("t3code", "fix/new", "wear-code", "feat/mid", "feat/old"), VoiceWords.of(state, "p2"))
    }
}
