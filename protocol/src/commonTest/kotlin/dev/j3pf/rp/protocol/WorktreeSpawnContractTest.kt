package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun hostWorktreeRemoveRoundTripAndManagedPathDetection() {
        val req = HostWorktreeRemove(machineId = "m1", path = "/home/user/.rp-worktrees/demo", force = false)
        val decodedReq = RpJson.decodeFromString(HostWorktreeRemove.serializer(), RpJson.encodeToString(HostWorktreeRemove.serializer(), req))
        assertEquals(req, decodedReq)

        val res =
            RpJson.decodeFromString(
                HostWorktreeRemoveResult.serializer(),
                """{"ok":false,"path":"/home/user/.rp-worktrees/demo","dirty":true,"error":"dirty"}""",
            )
        assertFalse(res.ok)
        assertTrue(res.dirty)
        assertEquals("dirty", res.error)

        assertTrue(isManagedWorktreePath("/home/user/projects/.rp-worktrees/webapp-feat-demo"))
        assertTrue(isManagedWorktreePath("/home/user/projects/.rp-worktrees/webapp-feat-demo/"))
        assertTrue(isManagedWorktreePath("""C:\dev\projects\.rp-worktrees\feat-a"""))
        assertFalse(isManagedWorktreePath(null))
        assertFalse(isManagedWorktreePath(""))
        assertFalse(isManagedWorktreePath("/home/user/projects/webapp"))
        assertFalse(isManagedWorktreePath("/home/user/projects/.rp-worktrees"))
        assertFalse(isManagedWorktreePath("/home/user/projects/.rp-worktrees/"))
        assertFalse(isManagedWorktreePath("/home/user/projects/.rp-worktrees/feat/subdir"))
        assertFalse(isManagedWorktreePath("/.rp-worktrees/feat"))
        assertFalse(isManagedWorktreePath("/home/user/.rp-worktrees/.."))
    }
}
