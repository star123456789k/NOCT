package com.prism.music.custom

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 커스텀 JSON 캐시/설정 파일의 안전한 원자적 저장과 LRU 디스크·메모리 용량 관리를 담당하는 공통 유틸리티.
 * - 임시 파일(`.tmp`)에 기록하고 `fsync` 후 `renameTo`로 교체하므로 저장 도중 강제 종료되어도 기존 파일이 깨지거나 0바이트가 되지 않습니다.
 * - per-file 캐시 디렉터리의 파일 개수 및 총 바이트 상한을 LRU(수정 시각 오래된 순)로 정리해 무한 누적을 방지합니다.
 */
internal object CustomDiskIo {
    private val tmpSeq = AtomicInteger(0)

    /**
     * [file]에 [text]를 UTF-8로 원자적으로 기록합니다.
     * 임시 파일에 전부 기록한 뒤 `renameTo`로 교체하며, 동일 디렉터리 교체 실패 시 안전 폴백을 수행합니다.
     */
    @Throws(IOException::class)
    fun writeTextAtomic(file: File, text: String) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val seq = tmpSeq.incrementAndGet() and 0x7FFFFFFF
        val tmp = File(parent ?: File("."), ".${file.name}.${Thread.currentThread().id}.$seq.tmp")
        var renamed = false
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(text.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (tmp.renameTo(file)) {
                renamed = true
                return
            }
            // 일부 파일시스템/Windows 환경에서는 대상이 존재하면 renameTo가 실패할 수 있어 교체 폴백 수행
            if (file.exists() && file.delete() && tmp.renameTo(file)) {
                renamed = true
                return
            }
            // 최후 폴백: 복사 후 임시 파일 정리
            tmp.copyTo(file, overwrite = true)
            renamed = true
        } finally {
            if (!renamed && tmp.exists()) {
                runCatching { tmp.delete() }
            } else if (renamed && tmp.exists() && tmp != file) {
                runCatching { tmp.delete() }
            }
        }
    }

    /**
     * 디렉터리 내 캐시 파일이 [maxFiles] 또는 [maxTotalBytes]를 초과하면
     * `lastModified`가 가장 오래된 파일부터 삭제해 목표 상한 이하로 유지합니다.
     */
    fun pruneCacheDirectory(
        dir: File,
        maxFiles: Int,
        maxTotalBytes: Long,
        fileFilter: (File) -> Boolean = { it.isFile && it.name.endsWith(".json") && !it.name.endsWith(".tmp") },
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        val files = dir.listFiles()?.filter(fileFilter) ?: return 0
        if (files.isEmpty()) return 0

        var totalBytes = 0L
        for (f in files) totalBytes += f.length()
        if (files.size <= maxFiles && totalBytes <= maxTotalBytes) return 0

        // 오래된 파일부터 제거 (목표의 ~85%까지 정리해 매 쓰기마다 반복 정리가 일어나지 않도록 함)
        val targetFiles = (maxFiles * 85 / 100).coerceAtLeast(1)
        val targetBytes = (maxTotalBytes * 85L / 100L).coerceAtLeast(1L)
        val sorted = files.sortedBy { it.lastModified() }
        var remainingFiles = files.size
        var removed = 0
        for (f in sorted) {
            if (remainingFiles <= targetFiles && totalBytes <= targetBytes) break
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                remainingFiles -= 1
                totalBytes = (totalBytes - len).coerceAtLeast(0L)
                removed += 1
            }
        }
        return removed
    }

    /**
     * `ConcurrentHashMap`이 [maxEntries]를 초과할 때 초과분(+여유분)을 정리해
     * 장시간 사용 중 메모리 무한 증가를 방지합니다.
     */
    fun <K, V> trimConcurrentMap(map: ConcurrentHashMap<K, V>, maxEntries: Int) {
        if (maxEntries <= 0 || map.size <= maxEntries) return
        val target = (maxEntries * 9 / 10).coerceAtLeast(1)
        val toRemove = map.size - target
        if (toRemove <= 0) return
        val iter = map.keys.iterator()
        var removed = 0
        while (removed < toRemove && iter.hasNext()) {
            val k = iter.next()
            if (map.remove(k) != null) removed++
        }
    }
}
