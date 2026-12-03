package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorktreeSpawnContractTest {
    @Test
    fun hostSpawnAndSpawnedRoundTripWorktreeFields() {
        val req =
            HostSpawn(
                machineId = "m1",
                cwd = "/repo",
                worktree = HostWorktreeSpec(branch = "feat/wt", baseRef = "main"),
            )
        val encoded = RpJson.encodeToString(HostSpawn.serializer(), req)
        val decoded = RpJson.decodeFromString(HostSpawn.serializer(), encoded)
        assertEquals("feat/wt", decoded.worktree?.branch)
        assertEquals("main", decoded.worktree?.baseRef)

        val respJson =
            """{"spawnId":"sp1","backend":"tmux","worktreePath":"/repo/.rp-worktrees/wt","worktreeBranch":"feat/wt"}"""
        val resp = RpJson.decodeFromString(HostSpawned.serializer(), respJson)
        assertEquals("/repo/.rp-worktrees/wt", resp.worktreePath)
        assertEquals("feat/wt", resp.worktreeBranch)

        val legacy = RpJson.decodeFromString(HostSpawned.serializer(), """{"spawnId":"sp2"}""")
        assertNull(legacy.worktreePath)
        assertNull(legacy.worktreeBranch)
    }
}
