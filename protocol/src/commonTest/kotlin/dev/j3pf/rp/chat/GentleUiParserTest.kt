package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.RpJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GentleUiParserTest {
    private fun obj(json: String): JsonObject = RpJson.parseToJsonElement(json).jsonObject

    @Test
    fun parsesChecklistWithNestedItemsAndStatuses() {
        val surface =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "migration-plan",
                      "version": 3,
                      "kind": "checklist",
                      "title": "Migration plan",
                      "spec": {
                        "mode": "run",
                        "items": [
                          { "id": "backup", "label": "Back up DB", "done": true },
                          {
                            "id": "migrate",
                            "label": "Run migrations",
                            "status": "running",
                            "items": [
                              { "id": "users", "label": "users table", "status": "done" },
                              { "id": "orders", "label": "orders table", "status": "failed", "note": "FK error" }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        assertNotNull(surface)
        assertEquals("migration-plan", surface.id)
        assertEquals(3, surface.version)
        assertEquals("checklist", surface.kind)
        val spec = assertIs<GentleUiSpec.Checklist>(surface.spec)
        assertTrue(spec.isRunPlan)
        assertEquals(4, spec.totalCount)
        assertEquals(2, spec.doneCount)
        assertEquals("failed", spec.items[1].children[1].status)
        assertEquals("FK error", spec.items[1].children[1].note)
    }

    @Test
    fun parseChecklistAssignsUniqueFallbackIdsForNestedItems() {
        val surface =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "nested-fallback",
                      "version": 1,
                      "kind": "checklist",
                      "title": "Nested checklist",
                      "spec": {
                        "items": [
                          {
                            "label": "Parent A",
                            "items": [
                              { "label": "Child A0" },
                              "Child A1"
                            ]
                          },
                          {
                            "label": "Parent B",
                            "items": [
                              {
                                "label": "Child B0",
                                "items": [
                                  { "label": "Grandchild B00" }
                                ]
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val spec = assertIs<GentleUiSpec.Checklist>(surface?.spec)
        assertEquals("item-0", spec.items[0].id)
        assertEquals("item-0/item-0", spec.items[0].children[0].id)
        assertEquals("item-0/item-1", spec.items[0].children[1].id)
        assertEquals("item-1", spec.items[1].id)
        assertEquals("item-1/item-0", spec.items[1].children[0].id)
        assertEquals("item-1/item-0/item-0", spec.items[1].children[0].children[0].id)

        val allIds =
            buildList {
                fun collect(list: List<ChecklistItem>) {
                    for (item in list) {
                        add(item.id)
                        collect(item.children)
                    }
                }
                collect(spec.items)
            }
        assertEquals(allIds.size, allIds.toSet().size)
    }

    @Test
    fun parsesTableChartKanbanAndReviewSurfaces() {
        val table =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "t1",
                      "version": 1,
                      "kind": "table",
                      "title": "Flaky tests",
                      "spec": {
                        "columns": [
                          { "key": "name", "label": "Test" },
                          { "key": "fails", "label": "Fails", "type": "number" },
                          { "key": "state", "type": "status" }
                        ],
                        "rows": [
                          { "id": "login", "cells": { "name": "login flow", "fails": 4, "state": "failing" } }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val tSpec = assertIs<GentleUiSpec.Table>(table?.spec)
        assertEquals("right", tSpec.columns[1].align)
        assertEquals("4", tSpec.rows[0].cells["fails"])
        assertEquals("failing", tSpec.rows[0].cells["state"])

        val chart =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "c1",
                      "version": 1,
                      "kind": "chart",
                      "title": "p95 latency",
                      "spec": {
                        "type": "line",
                        "labels": ["Mon", "Tue", "Wed"],
                        "series": [{ "name": "api", "values": [120, 135, 98] }],
                        "unit": "ms"
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val cSpec = assertIs<GentleUiSpec.Chart>(chart?.spec)
        assertEquals("line", cSpec.chartType)
        assertEquals("ms", cSpec.unit)
        assertEquals(listOf(120.0, 135.0, 98.0), cSpec.series[0].values)

        val kanban =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "k1",
                      "version": 1,
                      "kind": "kanban",
                      "title": "Sprint",
                      "spec": {
                        "columns": [{ "id": "todo", "label": "To do" }, { "id": "doing", "label": "Doing", "limit": 3 }],
                        "cards": [{ "id": "oauth", "title": "OAuth login", "column": "doing", "tags": ["backend"] }]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val kSpec = assertIs<GentleUiSpec.Kanban>(kanban?.spec)
        assertEquals(3, kSpec.columns[1].limit)
        assertEquals(listOf("backend"), kSpec.cards[0].tags)

        val review =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "r1",
                      "version": 1,
                      "kind": "review",
                      "title": "Rename login",
                      "spec": {
                        "summary": "login -> signIn",
                        "files": [
                          {
                            "path": "src/auth.ts",
                            "hunks": [
                              {
                                "id": "h1",
                                "header": "export function",
                                "lines": [" export function", "-login(u) {", "+signIn(u) {"]
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val rSpec = assertIs<GentleUiSpec.Review>(review?.spec)
        assertEquals(1, rSpec.addedLines)
        assertEquals(1, rSpec.deletedLines)
        assertEquals("src/auth.ts", rSpec.files[0].path)
    }

    @Test
    fun parsesTier2OutlinesClosedAndRejectsMalformedInput() {
        val diagram =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "d1",
                      "version": 1,
                      "kind": "diagram",
                      "title": "Architecture",
                      "spec": {
                        "direction": "LR",
                        "nodes": [{ "id": "app", "label": "Rp-app", "kind": "service" }],
                        "edges": [{ "from": "app", "to": "relay", "label": "WS" }]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val dSpec = assertIs<GentleUiSpec.Diagram>(diagram?.spec)
        assertEquals("LR", dSpec.direction)
        assertEquals(1, dSpec.nodes.size)
        assertEquals(1, dSpec.edges.size)

        val closed =
            parseGentleUiSurface(
                obj("""{"id":"d1","version":2,"kind":"diagram","title":"Architecture","spec":null,"closed":true}"""),
            )
        assertNotNull(closed)
        assertTrue(closed.closed)
        assertIs<GentleUiSpec.Generic>(closed.spec)

        assertNull(parseGentleUiSurface(null))
        assertNull(parseGentleUiSurface(obj("""{"kind":"table"}""")))
    }

    @Test
    fun parseChartSanitizesNonFiniteNumericValues() {
        val chart =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "c-nan",
                      "version": 1,
                      "kind": "chart",
                      "title": "Non-finite",
                      "spec": {
                        "type": "pie",
                        "labels": ["A", "B", "C", "D"],
                        "series": [{ "name": "s", "values": ["NaN", "Infinity", "-Infinity", 42] }]
                      }
                    }
                    """.trimIndent(),
                ),
            )
        val cSpec = assertIs<GentleUiSpec.Chart>(chart?.spec)
        assertEquals(listOf(0.0, 0.0, 0.0, 42.0), cSpec.series[0].values)
    }

    @Test
    fun chatReducerExtractsGentleUiSurfaceFromToolEndAndSnapshotWithoutLosingItOnFollowup() {
        val detailsJson =
            """
            {
              "id": "plan-1",
              "version": 1,
              "kind": "checklist",
              "title": "Release steps",
              "spec": { "items": [{ "id": "a", "label": "Build APK", "done": true }] }
            }
            """.trimIndent()

        var state = ChatState()
        state =
            ChatReducer.reduce(
                state,
                AgentEvent(
                    epoch = "e1",
                    seq = 1,
                    e =
                        obj(
                            """
                            {
                              "type": "tool_execution_end",
                              "toolCallId": "tc-1",
                              "toolName": "gentle_ui",
                              "isError": false,
                              "result": {
                                "content": [{ "type": "text", "text": "Shown checklist" }],
                                "details": $detailsJson
                              }
                            }
                            """.trimIndent(),
                        ),
                ),
                now = 1000L,
            )
        val run = state.tools["tc-1"]
        val surface = run?.gentleUi
        assertNotNull(surface)
        assertEquals("Release steps", surface.title)

        // Follow-up message_end toolResult without details preserves gentleUi
        state =
            ChatReducer.reduce(
                state,
                AgentEvent(
                    epoch = "e1",
                    seq = 2,
                    e =
                        obj(
                            """
                            {
                              "type": "message_end",
                              "message": {
                                "role": "toolResult",
                                "toolCallId": "tc-1",
                                "toolName": "gentle_ui",
                                "content": [{ "type": "text", "text": "Shown checklist" }]
                              }
                            }
                            """.trimIndent(),
                        ),
                ),
                now = 1010L,
            )
        assertEquals("Release steps", state.tools["tc-1"]?.gentleUi?.title)

        // Snapshot hydration also restores gentleUi from tool_result entry details
        val hydrated =
            ChatReducer.applyEntries(
                ChatState(),
                listOf(
                    Entry(
                        eid = "e-tool",
                        kind = EntryKind.TOOL_RESULT,
                        at = 1000L,
                        msg =
                            obj(
                                """
                                {
                                  "role": "toolResult",
                                  "toolCallId": "tc-snap",
                                  "toolName": "gentle_ui",
                                  "content": [{ "type": "text", "text": "Shown checklist" }],
                                  "details": $detailsJson
                                }
                                """.trimIndent(),
                            ),
                    ),
                ),
                epoch = "e1",
            )
        assertEquals("Release steps", hydrated.tools["tc-snap"]?.gentleUi?.title)
    }

    @Test
    fun toolExecutionUpdateExtractsBlockingWaitTrueGentleUiSurface() {
        val detailsJson =
            """
            {
              "id": "rev-wait",
              "version": 1,
              "kind": "review",
              "title": "Review auth changes",
              "spec": {
                "summary": "Check auth hunk",
                "files": [
                  {
                    "path": "src/auth.ts",
                    "hunks": [
                      { "id": "h1", "header": "login()", "lines": ["-old()", "+new()"] }
                    ]
                  }
                ]
              }
            }
            """.trimIndent()
        var state = ChatState()
        state =
            ChatReducer.reduce(
                state,
                AgentEvent(
                    epoch = "e1",
                    seq = 1,
                    e =
                        obj(
                            """
                            {
                              "type": "tool_execution_update",
                              "toolCallId": "tc-wait",
                              "toolName": "gentle_ui",
                              "partialResult": {
                                "content": [{ "type": "text", "text": "Waiting for review" }],
                                "details": $detailsJson
                              }
                            }
                            """.trimIndent(),
                        ),
                ),
                now = 2000L,
            )
        val surface = state.tools["tc-wait"]?.gentleUi
        assertNotNull(surface)
        assertEquals("rev-wait", surface.id)
        val spec = assertIs<GentleUiSpec.Review>(surface.spec)
        assertEquals(1, spec.totalHunks)
        assertEquals(0, spec.decidedHunks)
        assertNotNull(surface.rawSpec)

        val cmd = buildReviewDecisionsEvent(surface, spec, mapOf("h1" to "accepted"), mapOf("h1" to "LGTM"))
        assertTrue(cmd.startsWith("/gentle-ui:event "))
        val parsed = RpJson.parseToJsonElement(cmd.removePrefix("/gentle-ui:event ")).jsonObject
        assertEquals("rev-wait", parsed["id"]?.toString()?.trim('"'))
        assertEquals("1", parsed["version"]?.toString())
        assertTrue(cmd.contains("\"op\":\"decide\""))
        assertTrue(cmd.contains("\"decision\":\"accepted\""))
        assertTrue(cmd.contains("\"comment\":\"LGTM\""))
    }

    @Test
    fun buildsStructuredGentleUiEventsForChecklistKanbanAndForm() {
        val checklist =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "cl-1",
                      "version": 2,
                      "kind": "checklist",
                      "title": "Plan",
                      "spec": {
                        "run": true,
                        "items": [{ "id": "s1", "label": "Step 1", "done": false }]
                      }
                    }
                    """.trimIndent(),
                ),
            )!!
        val clSpec = assertIs<GentleUiSpec.Checklist>(checklist.spec)
        assertTrue(clSpec.isRunPlan)
        val toggleCmd = buildChecklistToggleEvent(checklist, clSpec.items, mapOf("s1" to true))
        assertTrue(toggleCmd.startsWith("/gentle-ui:event "))
        assertTrue(toggleCmd.contains("\"op\":\"toggle\""))
        assertTrue(toggleCmd.contains("\"status\":\"done\""))
        val runCmd = buildChecklistRunEvent(checklist, mode = "next", itemId = "s1")
        assertTrue(runCmd.contains("\"op\":\"run\""))
        assertTrue(runCmd.contains("\"mode\":\"next\""))

        val kanban =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "kb-1",
                      "version": 1,
                      "kind": "kanban",
                      "title": "Tasks",
                      "spec": {
                        "columns": [
                          { "id": "todo", "label": "Todo" },
                          { "id": "doing", "label": "Doing", "starts": true }
                        ],
                        "cards": [{ "id": "c1", "title": "Fix bug", "column": "todo" }]
                      }
                    }
                    """.trimIndent(),
                ),
            )!!
        val kbSpec = assertIs<GentleUiSpec.Kanban>(kanban.spec)
        assertTrue(kbSpec.columns[1].starts)
        val moveCmd = buildKanbanMoveEvent(kanban, kbSpec, "c1", kbSpec.columns[1])
        assertTrue(moveCmd.contains("\"op\":\"order\""))
        assertTrue(moveCmd.contains("\"op\":\"dispatch\""))
        assertTrue(moveCmd.contains("\"card\":\"c1\""))

        val form =
            parseGentleUiSurface(
                obj(
                    """
                    {
                      "id": "fm-1",
                      "version": 1,
                      "kind": "form",
                      "title": "Deploy",
                      "spec": {
                        "submitLabel": "Launch",
                        "fields": [
                          { "id": "env", "label": "Env", "type": "select", "options": ["staging", "prod"], "default": "staging" },
                          { "id": "dry", "label": "Dry run", "type": "boolean" }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )!!
        val fmSpec = assertIs<GentleUiSpec.Form>(form.spec)
        assertEquals("Launch", fmSpec.submitLabel)
        assertEquals("staging", fmSpec.fields[0].defaultValue)
        val formCmd = buildFormSubmitEvent(form, fmSpec.fields, mapOf("env" to "prod", "dry" to "Sí"))
        assertTrue(formCmd.contains("\"op\":\"submit\""))
        assertTrue(formCmd.contains("\"submitted\":true"))
        assertTrue(formCmd.contains("\"dry\":true"))
    }
}
