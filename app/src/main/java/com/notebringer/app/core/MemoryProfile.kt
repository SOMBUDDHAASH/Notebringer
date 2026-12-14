package com.notebringer.app.core

import android.app.ActivityManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class MemoryTier {
    LOW,
    STANDARD
}

data class MemoryTierConfig(
    val tier: MemoryTier,
    val pdfCacheMaxBytes: Int,
    val pdfBucketEdgesPx: IntArray,
    val pdfMaxDisplayEdgePx: Int,
    val decodedStrokeCachePages: Int,
    val latexBitmapCacheMaxBytes: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryTierConfig) return false
        return tier == other.tier &&
            pdfCacheMaxBytes == other.pdfCacheMaxBytes &&
            pdfBucketEdgesPx.contentEquals(other.pdfBucketEdgesPx) &&
            pdfMaxDisplayEdgePx == other.pdfMaxDisplayEdgePx &&
            decodedStrokeCachePages == other.decodedStrokeCachePages &&
            latexBitmapCacheMaxBytes == other.latexBitmapCacheMaxBytes
    }

    override fun hashCode(): Int {
        var result = tier.hashCode()
        result = 31 * result + pdfCacheMaxBytes
        result = 31 * result + pdfBucketEdgesPx.contentHashCode()
        result = 31 * result + pdfMaxDisplayEdgePx
        result = 31 * result + decodedStrokeCachePages
        result = 31 * result + latexBitmapCacheMaxBytes
        return result
    }
}

/**
 * Pure-Kotlin memory-tier classifier targeting smooth OOM-free behavior on 4 GB RAM tablets.
 */
object MemoryProfileResolver {

    /** 4.5 GiB ceiling cleanly classifies 4 GB nominal devices (reporting ~3.6–4.0 GiB) as LOW tier. */
    const val LOW_RAM_THRESHOLD_BYTES: Long = 4_831_838_208L // 4.5 * 1024^3

    fun resolve(totalMemBytes: Long, isLowRamDevice: Boolean): MemoryTierConfig =
        if (isLowRamDevice || totalMemBytes <= LOW_RAM_THRESHOLD_BYTES) {
            MemoryTierConfig(
                tier = MemoryTier.LOW,
                pdfCacheMaxBytes = 24 * 1024 * 1024,
                pdfBucketEdgesPx = intArrayOf(600, 1024, 1600),
                pdfMaxDisplayEdgePx = 1600,
                decodedStrokeCachePages = 4,
                latexBitmapCacheMaxBytes = 12 * 1024 * 1024
            )
        } else {
            MemoryTierConfig(
                tier = MemoryTier.STANDARD,
                pdfCacheMaxBytes = 48 * 1024 * 1024,
                pdfBucketEdgesPx = intArrayOf(720, 1240, 1860, 2200),
                pdfMaxDisplayEdgePx = 2200,
                decodedStrokeCachePages = 8,
                latexBitmapCacheMaxBytes = 24 * 1024 * 1024
            )
        }

    fun resolveFromContext(context: Context): MemoryTierConfig {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        val totalBytes = if (am != null) {
            am.getMemoryInfo(memInfo)
            memInfo.totalMem
        } else {
            LOW_RAM_THRESHOLD_BYTES
        }
        val lowRam = am?.isLowRamDevice == true || (am != null && am.memoryClass <= 192)
        return resolve(totalMemBytes = totalBytes, isLowRamDevice = lowRam)
    }
}

@Singleton
class MemoryProfile @Inject constructor(
    @ApplicationContext context: Context
) {
    val config: MemoryTierConfig = MemoryProfileResolver.resolveFromContext(context).also {
        activeBucketEdges = it.pdfBucketEdgesPx
        activeMaxPdfEdgePx = it.pdfMaxDisplayEdgePx
    }

    companion object {
        @Volatile
        internal var activeBucketEdges: IntArray = intArrayOf(720, 1240, 1860, 2200)

        @Volatile
        internal var activeMaxPdfEdgePx: Int = 2200
    }
}
