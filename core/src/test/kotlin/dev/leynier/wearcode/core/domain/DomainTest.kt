package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun json(text: String) = T3Json.parseToJsonElement(text).jsonObject

private fun thread(
    id: String,
    status: String = "completed",
    extra: String = "",
    lineage: String = """{"parentThreadId":null,"relationshipToParent":null,"rootThreadId":"$id"}""",
    updatedAt: String = "2026-11-27T10:00:00.000Z",
) = """{"id":"$id","projectId":"p1","title":"T $id","status":"$status","lineage":$lineage,
  "pendingRuntimeRequest":null,"latestVisibleMessage":{"id":"m","role":"assistant","text":"hola","updatedAt":"$updatedAt"},
  "archivedAt":null,"deletedAt":null,"settledAt":null,"updatedAt":"$updatedAt","activeRunId":null,
  "modelSelection":{"instanceId":"codex","model":"gpt-x"},"runtimeMode":"approval-required",
  "pullRequests":[{"snapshot":{"big":"payload"}}] $extra}"""

private fun snapshot(vararg threads: String, projects: String = """[{"id":"p1","title":"Proj","defaultModelSelection":null,"updatedAt":"2026-11-01T00:00:00.000Z","archivedAt":null}]""") =
    json("""{"kind":"snapshot","snapshot":{"schemaVersion":1,"snapshotSequence":40,"threads":[${threads.joinToString(",")}],"archivedThreads":[],"projects":$projects}}""")

private val NOW = Instant.parse("2026-11-27T12:00:00Z")

class ShellStateTest {
    @Test fun snapshotThenDeltasAdvanceSequence() {
        var state = ShellState().apply(snapshot(thread("a"), thread("b")))
        assertEquals(40, state.sequence)
        assertEquals(2, state.threads.size)
        state = state.apply(json("""{"kind":"thread.updated","sequence":42,"location":"active","thread":${thread("a", status = "running")}}"""))
        assertEquals("running", state.threads["a"]!!.status)
        assertEquals(42, state.sequence)
        state = state.apply(json("""{"kind":"thread.removed","sequence":41,"location":"active","threadId":"b"}"""))
        assertEquals(42, state.sequence)
        assertNull(state.threads["b"])
        state = state.apply(json("""{"kind":"synchronized"}"""))
        assertTrue(state.synchronized)
        assertFalse(state.apply(json("""{"kind":"snapshot-required"}""")).hasSnapshot)
    }

    @Test fun enrichmentSnapshotOnlyMergesProjects() {
        var state = ShellState().apply(snapshot(thread("a"), thread("b")))
        state = state.apply(json("""{"kind":"snapshot","resolvedRepositoryIdentityRoots":["/r"],"snapshot":{"schemaVersion":1,"snapshotSequence":40,"threads":[],"archivedThreads":[],"projects":[{"id":"p1","title":"Renamed","updatedAt":"2026-11-02T00:00:00.000Z","archivedAt":null}]}}"""))
        assertEquals(2, state.threads.size)
        assertEquals("Renamed", state.projects["p1"]!!.title)
    }

    @Test fun unknownKindsAreIgnored() {
        val state = ShellState().apply(snapshot(thread("a")))
        assertEquals(state, state.apply(json("""{"kind":"something.new","sequence":99}""")))
    }

    @Test fun survivesSerializationRoundTrip() {
        val state = ShellState().apply(snapshot(thread("a", extra = ""","pendingRuntimeRequest":{"id":"r","kind":"command","createdAt":"2026-11-27T11:00:00Z"}""")))
        val encoded = T3Json.encodeToString(ShellState.serializer(), state)
        assertEquals(state, T3Json.decodeFromString(ShellState.serializer(), encoded))
        assertEquals("settle", Commands.settle("t")["type"].toString().trim('"').substringAfter("thread."))
        assertEquals("user", Commands.unsettle("t")["reason"].toString().trim('"'))
        assertFalse(encoded.contains("pullRequests"))
    }
}

class ThreadListTest {
    private fun row(id: String, status: String = "completed", extra: String = "", lineage: String? = null, updatedAt: String = "2026-11-27T10:00:00.000Z") =
        ThreadRow.parse(json(if (lineage != null) thread(id, status, extra, lineage, updatedAt) else thread(id, status, extra, updatedAt = updatedAt)))!!

    @Test fun statusPriorityMatchesMobile() {
        assertEquals(ThreadStatus.Approval, ThreadList.status(row("a", "running", ""","pendingRuntimeRequest":{"id":"r","kind":"command","createdAt":null},"pendingGuestMessageCount":2""")))
        assertEquals(ThreadStatus.Input, ThreadList.status(row("a", "running", ""","pendingRuntimeRequest":{"id":"r","kind":"user_input","createdAt":null}""")))
        assertEquals(ThreadStatus.GuestRequest, ThreadList.status(row("a", "running", ""","pendingGuestMessageCount":1""")))
        assertEquals(ThreadStatus.BlockedOnThread, ThreadList.status(row("a", "running", ""","blockedOnThreadWait":true""")))
        assertEquals(ThreadStatus.Working, ThreadList.status(row("a", "completed", ""","activityRunStatus":"starting"""")))
        assertEquals(ThreadStatus.Waiting, ThreadList.status(row("a", "idle")))
        assertEquals(ThreadStatus.Limited, ThreadList.status(row("a", "failed", ""","lastErrorClass":"usage_limit"""")))
        assertEquals(ThreadStatus.Failed, ThreadList.status(row("a", "failed")))
        assertEquals(ThreadStatus.Ready, ThreadList.status(row("a", "interrupted")))
        // auth_refresh is neither an approval nor a question.
        assertEquals(ThreadStatus.Ready, ThreadList.status(row("a", "completed", ""","pendingRuntimeRequest":{"id":"r","kind":"auth_refresh","createdAt":null}""")))
    }

    @Test fun subagentRequestSurfacesOnListedAncestorAndChildIsHidden() {
        val sub = """{"parentThreadId":"parent","relationshipToParent":"subagent","rootThreadId":"parent"}"""
        val subSub = """{"parentThreadId":"child","relationshipToParent":"subagent","rootThreadId":"parent"}"""
        val state = ShellState().apply(snapshot(
            thread("parent", "running"),
            thread("child", "running", lineage = sub),
            thread("grandchild", "running", ""","pendingRuntimeRequest":{"id":"r9","kind":"command","createdAt":null}""", lineage = subSub),
        ))
        val items = ThreadList.build(state, NOW)
        assertEquals(listOf("parent"), items.map { it.id })
        assertEquals(ThreadStatus.Approval, items.single().status)
        assertEquals("grandchild", items.single().requests.single().first)
    }

    @Test fun hidesSideChatsAndArchived() {
        val side = """{"parentThreadId":"x","relationshipToParent":null,"rootThreadId":"x","sideChat":true}"""
        val state = ShellState().apply(snapshot(
            thread("work", "running"),
            thread("side", "running", lineage = side),
            thread("old", extra = ""","archivedAt":"2026-11-01T00:00:00Z""""),
            thread("done"),
        ))
        val items = ThreadList.build(state, NOW)
        assertEquals(listOf("work", "done"), items.map { it.id })
    }

    @Test fun sectionsFollowT3Shelves() {
        val snoozed = ""","snoozedUntil":"2026-11-27T18:00:00Z","snoozedAt":"2026-11-27T11:00:00Z""""
        val state = ShellState().apply(json("""{"kind":"snapshot","snapshot":{"schemaVersion":1,"snapshotSequence":1,"threads":[
            ${thread("ask", "running", ""","pendingRuntimeRequest":{"id":"r","kind":"command","createdAt":null}""")},
            ${thread("run", "running")},
            ${thread("idle", "idle")},
            ${thread("done", "completed")},
            ${thread("pin", "completed", ""","pinnedAt":"2026-11-20T00:00:00Z"""")},
            ${thread("zz", "completed", snoozed)},
            ${thread("set", "completed", ""","settledOverride":"settled","settledAt":"2026-11-26T00:00:00Z"""")},
            ${thread("plan", "completed", ""","interactionMode":"plan","hasActionableProposedPlan":true,"latestRunId":"r1"""")}
          ],"archivedThreads":[],"projects":[],"olderSettled":{"before":"2026-11-20T00:00:00Z","asOfSequence":1,"counts":[{"projectId":"p1","count":7},{"projectId":"p2","count":5}]}}}"""))
        val sections = ThreadList.sections(state, NOW)
        assertEquals(listOf("pin"), sections[ThreadSection.Pinned].map { it.id })
        assertEquals(setOf("run", "idle"), sections[ThreadSection.Working].map { it.id }.toSet())
        assertEquals("ask", sections[ThreadSection.Done].first().id)
        assertEquals(setOf("ask", "done", "plan"), sections[ThreadSection.Done].map { it.id }.toSet())
        assertEquals(ThreadSection.entries, listOf(ThreadSection.Pinned, ThreadSection.Done, ThreadSection.Working, ThreadSection.Snoozed, ThreadSection.Settled))
        assertEquals(listOf("zz"), sections[ThreadSection.Snoozed].map { it.id })
        assertEquals(listOf("set"), sections[ThreadSection.Settled].map { it.id })
        assertEquals(12, sections.olderSettledCount)
        assertEquals("2026-11-20T00:00:00Z", state.olderSettledAt)

        // A page of older rows joins the Settled shelf and moves the cursor past its last row.
        val older = ThreadRow.parse(json(thread("old", "completed", ""","settledOverride":"settled","settledAt":"2026-11-10T00:00:00Z"""")))!!
        val paged = state.withOlderSettledPage(listOf(older), remaining = 11)
        assertEquals(listOf("set", "old"), ThreadList.sections(paged, NOW)[ThreadSection.Settled].map { it.id })
        assertEquals(11, paged.olderSettledCount)
        assertEquals("2026-11-10T00:00:00Z" to "old", paged.olderSettledAt to paged.olderSettledAfterId)
    }

    @Test fun snoozedHiddenUntilItRaisesHand() {
        val snoozed = ""","snoozedUntil":"2026-11-27T18:00:00Z","snoozedAt":"2026-11-27T11:00:00Z""""
        val quiet = ShellState().apply(snapshot(thread("s", "completed", snoozed)))
        assertTrue(ThreadList.build(quiet, NOW).isEmpty())

        val oldQuestion = """$snoozed,"pendingRuntimeRequest":{"id":"q","kind":"user_input","createdAt":"2026-11-27T10:00:00Z"}"""
        assertTrue(ThreadList.build(ShellState().apply(snapshot(thread("s", "running", oldQuestion))), NOW).isEmpty())

        val newQuestion = """$snoozed,"pendingRuntimeRequest":{"id":"q","kind":"user_input","createdAt":"2026-11-27T11:30:00Z"}"""
        assertEquals(1, ThreadList.build(ShellState().apply(snapshot(thread("s", "running", newQuestion))), NOW).size)

        val approval = """$snoozed,"pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"2026-11-27T10:00:00Z"}"""
        assertEquals(1, ThreadList.build(ShellState().apply(snapshot(thread("s", "running", approval))), NOW).size)

        val expired = ""","snoozedUntil":"2026-11-27T11:59:00Z","snoozedAt":"2026-11-27T11:00:00Z""""
        assertEquals(1, ThreadList.build(ShellState().apply(snapshot(thread("s", "completed", expired))), NOW).size)
    }

    @Test fun canSnoozeRules() {
        val state = ShellState().apply(snapshot(
            thread("a", "running", ""","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":null}"""),
            thread("b", "completed"),
            thread("c", "completed", ""","pendingGuestMessageCount":1"""),
            thread("d", "queued"),
        ))
        val byId = ThreadList.build(state, NOW).associateBy { it.id }
        assertFalse(Snooze.canSnooze(byId["a"]!!))
        assertTrue(Snooze.canSnooze(byId["b"]!!))
        assertFalse(Snooze.canSnooze(byId["c"]!!))
        assertFalse(Snooze.canSnooze(byId["d"]!!))
    }
}

class SnoozeTest {
    private val zone = ZoneId.of("America/Mexico_City")

    @Test fun presetsResolveAndSkipPast() {
        val now = ZonedDateTime.of(2026, 11, 27, 19, 0, 0, 0, zone) // Friday evening
        val options = Snooze.options(SnoozePreset.Defaults, now.toInstant(), zone).map { it.second }
        assertEquals(now.plusMinutes(60), options[0])
        assertEquals(now.plusMinutes(180), options[1])
        // "today 18:00" already passed.
        assertEquals(ZonedDateTime.of(2026, 11, 28, 9, 0, 0, 0, zone), options[2])
        assertEquals(ZonedDateTime.of(2026, 11, 30, 9, 0, 0, 0, zone), options[3])
        assertEquals(4, options.size)
    }

    @Test fun parsesServerPresets() {
        val presets = SnoozePreset.parseList(json("""{"snoozePresets":[{"kind":"after","minutes":30},{"kind":"at","day":"friday","time":"17:30"},{"kind":"bogus"}]}"""))
        assertEquals(listOf(SnoozePreset.After(30), SnoozePreset.At("friday", LocalTime.of(17, 30))), presets)
        assertEquals(SnoozePreset.Defaults, SnoozePreset.parseList(null))
    }
}

class TimelineTest {
    @Test fun lastEntriesInTranscriptOrder() {
        val projection = json("""{"visibleTurnItems":[
          {"position":2,"item":{"id":"a2","type":"assistant_message","text":"Listo, corrí los tests.","streaming":false,"status":"completed"}},
          {"position":0,"item":{"id":"u1","type":"user_message","text":"Arregla el login","status":"completed"}},
          {"position":1,"item":{"id":"c1","type":"command_execution","input":"npm test\n--watch=false","exitCode":1,"status":"completed"}},
          {"position":3,"item":{"id":"f1","type":"file_change","fileName":"src/auth/login.ts","additions":4,"deletions":2,"status":"completed"}},
          {"position":4,"item":{"id":"r1","type":"reasoning","text":"thinking","streaming":false}},
          {"position":5,"item":{"id":"t1","type":"todo_list","steps":[{"step":"a","status":"completed"},{"step":"b","status":"running"}],"status":"running"}}
        ]}""")
        val entries = Timeline.fromProjection(projection)
        assertEquals(listOf("u1", "c1", "a2", "f1", "t1"), entries.map { it.id })
        val command = entries[1] as TimelineEntry.Activity
        assertEquals("npm test", command.summary)
        assertTrue(command.failed)
        assertEquals("login.ts +4 −2", (entries[3] as TimelineEntry.Activity).summary)
        assertEquals("1/2 · b", (entries[4] as TimelineEntry.Activity).summary)
        assertEquals(2, Timeline.fromProjection(projection, limit = 2).size)
        assertEquals("./gradlew :core:test -q", Timeline.commandSummary("cd /home/me/p && ./gradlew :core:test -q"))
        assertEquals("python3 - <<'EOF'", Timeline.commandSummary("cd '/a b' && cd sub; python3 - <<'EOF'\nprint(1)\nEOF"))
        assertEquals("ls", Timeline.commandSummary("  ls  "))
        val blocks = Timeline.blocks(entries)
        assertEquals(listOf("u1", "tools-c1", "a2", "tools-f1"), blocks.map { it.key })
        assertEquals(1, (blocks[1] as TimelineBlock.Tools).failedCount)
        assertTrue((blocks[3] as TimelineBlock.Tools).running)
        assertEquals(2, (blocks[3] as TimelineBlock.Tools).entries.size)
    }
}

class RequestsTest {
    @Test fun matchesPendingRequestsToRows() {
        val projection = json("""{
          "runtimeRequests":[
            {"id":"r1","kind":"command","status":"pending","responseCapability":{"type":"live","providerSessionId":"s"}},
            {"id":"r2","kind":"user_input","status":"pending","responseCapability":{"type":"live","providerSessionId":"s"}},
            {"id":"r3","kind":"command","status":"resolved","responseCapability":{"type":"live","providerSessionId":"s"}},
            {"id":"r4","kind":"auth_refresh","status":"pending","responseCapability":{"type":"not_resumable","reason":"x"}}
          ],
          "turnItems":[
            {"id":"i1","type":"approval_request","requestId":"r1","requestKind":"command","prompt":"rm -rf build","options":[{"decision":"accept","label":"Allow"},{"decision":"decline","label":"Deny"}]}
          ],
          "visibleTurnItems":[
            {"position":3,"visibility":"local","item":{"id":"i2","type":"user_input_request","requestId":"r2","questions":[
              {"id":"q1","header":"DB","question":"Which DB?","options":[{"label":"Postgres","description":"pg","value":"pg"},{"label":"SQLite","description":"lite"}],"allowCustomAnswer":true},
              {"id":"q2","header":"","question":"Which branch?","options":[{"label":"main","description":""}]},
              {"id":"q3","header":"","question":"Pick one","options":[{"label":"a","description":""}],"allowCustomAnswer":false}
            ]}}
          ]}""")
        val requests = Requests.fromProjection("t", projection)
        assertEquals(3, requests.size)
        val approval = requests[0] as PendingRequest.Approval
        assertEquals("rm -rf build", approval.prompt)
        assertEquals(listOf("accept", "decline"), approval.options!!.map { it.decision })
        val questions = (requests[1] as PendingRequest.UserInput).questions
        val question = questions.first()
        // A missing flag allows a typed answer; only an explicit false hides it.
        assertEquals(listOf(true, true, false), questions.map { it.allowCustomAnswer })
        assertEquals(listOf("pg", "SQLite"), question.options.map { it.answer })
        assertTrue(question.allowCustomAnswer)
        assertFalse(requests[2].canRespond)
    }
}

class CommandsAndTaskTest {
    @Test fun commandPayloads() {
        val respond = Commands.respondApproval("t", "r", "accept", commandId = "c")
        assertEquals("runtime-request.respond", respond.str("type"))
        val answers = Commands.answerQuestions("t", "r", mapOf("q1" to listOf("pg"), "q2" to listOf("a", "b")), multiSelect = setOf("q2"))
        assertEquals("pg", answers["answers"]!!.jsonObject.str("q1"))
        assertEquals(2, (answers["answers"]!!.jsonObject["q2"] as JsonArray).size)
        val message = Commands.sendMessage("t", "sigue")
        assertEquals("mobile", message.str("creationSource"))
        assertEquals("start_immediately", message["dispatchMode"]!!.jsonObject.str("type"))
    }

    @Test fun stopFallsBackToInterrupt() {
        val row = ThreadRow.parse(json(thread("a", "running", ""","activeRunId":"run1"""")))!!
        assertEquals("thread.stop", Commands.stop(row, threadStopSupported = true)!!.str("type"))
        val interrupt = Commands.stop(row, threadStopSupported = false)!!
        assertEquals("run.interrupt", interrupt.str("type"))
        assertEquals("run1", interrupt.str("runId"))
        assertNull(Commands.stop(row.copy(activeRunId = null), threadStopSupported = false))
    }

    @Test fun newTaskDefaultsAndPlan() {
        val state = ShellState().apply(snapshot(thread("a", updatedAt = "2026-11-27T09:00:00Z")))
        val project = state.projects["p1"]!!
        val model = NewTask.modelFor(project, state, ServerSettingsView.Default)
        assertEquals("gpt-x", NewTask.modelLabel(model))
        assertEquals("approval-required", NewTask.runtimeModeFor(project, state))
        val plan = NewTask.plan(project, "  Arregla el login\nmás detalles", model!!, "auto", worktree = true, random = Random(1))
        assertEquals("Arregla el login", plan.title)
        assertTrue(plan.worktreeBranch!!.matches(Regex("t3/[0-9a-f]{8}")))
        val launch = Commands.launchThread(plan)
        assertEquals("worktree", launch["workspaceStrategy"]!!.jsonObject.str("type"))
        assertEquals("HEAD", launch["workspaceStrategy"]!!.jsonObject.str("baseRef"))
        assertEquals("root", Commands.launchThread(plan.copy(worktreeBranch = null))["workspaceStrategy"]!!.jsonObject.str("type"))
    }

    @Test fun lastUsedModelFollowsUserMessagesNotUpdates() {
        val older = thread("a", updatedAt = "2026-11-27T11:00:00Z", extra = ""","latestUserMessageAt":"2026-11-27T08:00:00Z"""").replace("gpt-x", "old-model")
        val newer = thread("b", updatedAt = "2026-11-27T09:00:00Z", extra = ""","latestUserMessageAt":"2026-11-27T09:00:00Z"""")
        val state = ShellState().apply(snapshot(older, newer))
        assertEquals("gpt-x", NewTask.modelLabel(NewTask.modelFor(state.projects["p1"]!!, state, ServerSettingsView.Default)))
    }

    @Test fun recentProjectsOrder() {
        val projects = """[
          {"id":"p1","title":"B","updatedAt":"2026-11-01T00:00:00Z","archivedAt":null},
          {"id":"p2","title":"A","updatedAt":"2026-11-02T00:00:00Z","archivedAt":null},
          {"id":"p3","title":"C","updatedAt":"2026-11-03T00:00:00Z","archivedAt":"2026-11-04T00:00:00Z"}]"""
        val state = ShellState().apply(snapshot(thread("a", updatedAt = "2026-11-27T09:00:00Z"), projects = projects))
        assertEquals(listOf("p1", "p2"), NewTask.recentProjects(state).map { it.id })
    }

    @Test fun projectFilterAndScratchHidden() {
        val projects = """[
          {"id":"p1","title":"Código Web","updatedAt":"2026-11-01T00:00:00Z","archivedAt":null,"workspaceRoot":"/w/web"},
          {"id":"p2","title":"Mobile","updatedAt":"2026-11-02T00:00:00Z","archivedAt":null,"workspaceRoot":"/w/mobile"},
          {"id":"s","title":"Scratch","updatedAt":"2026-11-03T00:00:00Z","archivedAt":null,"workspaceRoot":"/scratch"}]"""
        val state = ShellState().apply(snapshot(thread("a"), projects = projects))
        val listed = NewTask.recentProjects(state, "/scratch")
        assertEquals(setOf("p1", "p2"), listed.map { it.id }.toSet())
        assertEquals(listOf("p1"), listed.filter { NewTask.matches(it, "codigo") }.map { it.id })
        assertEquals("gpt-x", NewTask.modelLabel(NewTask.scratchModel(state, ServerSettingsView.Default)))
    }

    @Test fun threadMenuCommandsAndContinue() {
        assertEquals("thread.metadata.update", Commands.rename("t", " New name ").str("type"))
        assertEquals("New name", Commands.rename("t", " New name ").str("title"))
        assertEquals("true", Commands.regenerateTitle("t")["regenerateTitle"].toString())
        assertEquals("thread.delete", Commands.delete("t").str("type"))
        assertEquals("r1", Commands.continueRun("t", "r1").str("manualContinuationOfRunId"))
        val stopped = ThreadRow.parse(json(thread("a", "interrupted", ""","latestRunId":"r1"""")))!!
        assertEquals("r1", ThreadList.resumableRunId(ThreadItem(stopped, ThreadList.status(stopped), emptyList())))
        val limited = ThreadRow.parse(json(thread("b", "failed", ""","latestRunId":"r2","lastErrorClass":"usage_limit"""")))!!
        assertEquals("r2", ThreadList.resumableRunId(ThreadItem(limited, ThreadList.status(limited), emptyList())))
        val done = ThreadRow.parse(json(thread("c", "completed", ""","latestRunId":"r3"""")))!!
        assertNull(ThreadList.resumableRunId(ThreadItem(done, ThreadList.status(done), emptyList())))
    }

    @Test fun hostedLinkEncoding() {
        assertEquals("https://app.t3.codes/threads/env%2E1/th%20read%2A", ThreadLinks.hosted("env.1", "th read*"))
    }

    @Test fun summaryCountsAndTop() {
        val state = ShellState().apply(snapshot(
            thread("a", "running", ""","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":null}"""),
            thread("b", "running"),
            thread("c", "completed"),
        ))
        val summary = Summary.of(listOf("env" to ThreadList.build(state, NOW)), nowMs = 5, online = 1, total = 1)
        assertEquals(1, summary.needsUser)
        assertEquals(1, summary.working)
        assertEquals(listOf("a", "b"), summary.top.map { it.threadId })
    }
}

