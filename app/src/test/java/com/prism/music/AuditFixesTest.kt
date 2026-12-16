package com.prism.music

import com.prism.music.custom.AiReplayReportEngine
import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.custom.CustomBackupHelper
import com.prism.music.custom.CustomDiskIo
import com.prism.music.custom.vfx.OpticalParticlePool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class AuditFixesTest {

    @Test
    fun writeTextAtomic_overwritesCleanlyWithoutLeavingTempFiles() {
        val dir = Files.createTempDirectory("prism_atomic_test").toFile()
        try {
            val target = File(dir, "cache.json")
            CustomDiskIo.writeTextAtomic(target, """{"v":1}""")
            assertEquals("""{"v":1}""", target.readText(Charsets.UTF_8))

            CustomDiskIo.writeTextAtomic(target, """{"v":2,"text":"한글 테스트"}""")
            assertEquals("""{"v":2,"text":"한글 테스트"}""", target.readText(Charsets.UTF_8))

            val leftoverTemps = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue("Expected no leftover .tmp files, found: $leftoverTemps", leftoverTemps.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pruneCacheDirectory_evictsOldestFilesByCountAndBytes() {
        val dir = Files.createTempDirectory("prism_prune_test").toFile()
        try {
            val baseTime = 1_700_000_000_000L
            for (i in 1..20) {
                val f = File(dir, "entry_$i.json")
                f.writeText("x".repeat(200), Charsets.UTF_8)
                f.setLastModified(baseTime + i * 1_000L)
            }
            val removed = CustomDiskIo.pruneCacheDirectory(dir, maxFiles = 10, maxTotalBytes = 100_000L)
            assertTrue("Expected old files pruned", removed >= 10)
            val remaining = dir.listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()
            assertTrue("Expected <= 10 files remaining, got ${remaining.size}", remaining.size <= 10)
            // 가장 최신 파일은 남아 있고 가장 오래된 파일은 삭제되어야 함
            assertFalse(File(dir, "entry_1.json").exists())
            assertTrue(File(dir, "entry_20.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun trimConcurrentMap_enforcesUpperBound() {
        val map = ConcurrentHashMap<String, Int>()
        for (i in 1..250) map["k$i"] = i
        CustomDiskIo.trimConcurrentMap(map, maxEntries = 100)
        assertTrue("Expected map size <= 100, got ${map.size}", map.size <= 100)
    }

    @Test
    fun backupHelper_includesAudioSyncPresetsAndReplayReportCache() {
        assertTrue(
            "AudioSyncPresetStore.PREFS_NAME must be in CUSTOM_PREFS",
            AudioSyncPresetStore.PREFS_NAME in CustomBackupHelper.CUSTOM_PREFS,
        )
        assertTrue(
            "AiReplayReportEngine.CACHE_DIR_NAME must be in CUSTOM_FILE_DIRS",
            AiReplayReportEngine.CACHE_DIR_NAME in CustomBackupHelper.CUSTOM_FILE_DIRS,
        )
    }

    @Test
    fun opticalColorFilterCache_isBoundedByMaxLruCapacity() {
        val pool = OpticalParticlePool()
        for (i in 0 until (OpticalParticlePool.MAX_FILTER_CACHE + 64)) {
            pool.colorFilterFor(0x100000 + i * 0x040404)
        }
        assertTrue(
            "OpticalParticlePool colorFilterCache should never exceed ${OpticalParticlePool.MAX_FILTER_CACHE}, got ${pool.colorFilterCacheSize()}",
            pool.colorFilterCacheSize() <= OpticalParticlePool.MAX_FILTER_CACHE,
        )
    }
}
