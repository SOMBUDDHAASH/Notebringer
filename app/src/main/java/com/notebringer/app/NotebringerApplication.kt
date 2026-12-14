package com.notebringer.app

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.notebringer.app.core.CrashLogStore
import com.notebringer.app.core.MemoryProfile
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.repository.EditorRepository
import com.notebringer.app.data.security.NoteLockSessionStore
import com.notebringer.app.ui.editor.blocks.SharedLatexBitmapRenderer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NotebringerApplication : Application(), Application.ActivityLifecycleCallbacks {

    @Inject
    lateinit var noteLockSessionStore: NoteLockSessionStore

    @Inject
    lateinit var memoryProfile: MemoryProfile

    @Inject
    lateinit var pdfBackgroundRenderer: PdfBackgroundRenderer

    @Inject
    lateinit var editorRepository: EditorRepository

    private val mainHandler = Handler(Looper.getMainLooper())
    private var startedActivityCount = 0
    private var pendingBackgroundCheck: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        // Initialize shared singleton LaTeX renderer honoring the resolved memory tier early
        SharedLatexBitmapRenderer.getOrCreate(this, memoryProfile)
        registerActivityLifecycleCallbacks(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val latexRenderer = SharedLatexBitmapRenderer.getOrCreate(this, memoryProfile)
        @Suppress("DEPRECATION")
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                pdfBackgroundRenderer.evictAllCache()
                latexRenderer.evictAll()
                editorRepository.trimStrokeCache(1)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                pdfBackgroundRenderer.evictAllCache()
                latexRenderer.releaseIdleWebViewNow()
                editorRepository.trimStrokeCache(1)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                pdfBackgroundRenderer.trimCache(0.5f)
                latexRenderer.trimMemoryFraction(0.5f)
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        pdfBackgroundRenderer.evictAllCache()
        SharedLatexBitmapRenderer.getOrCreate(this, memoryProfile).evictAll()
        editorRepository.trimStrokeCache(0)
    }

    override fun onActivityStarted(activity: Activity) {
        pendingBackgroundCheck?.let { mainHandler.removeCallbacks(it) }
        pendingBackgroundCheck = null
        startedActivityCount++
    }

    override fun onActivityStopped(activity: Activity) {
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        if (startedActivityCount == 0 && !activity.isChangingConfigurations) {
            val check = Runnable {
                if (startedActivityCount == 0) {
                    noteLockSessionStore.onAppMovedToBackground()
                }
            }
            pendingBackgroundCheck = check
            mainHandler.postDelayed(check, BACKGROUND_LOCK_DEBOUNCE_MS)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) {
        noteLockSessionStore.clearExternalTransitionFlag()
    }
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        private const val BACKGROUND_LOCK_DEBOUNCE_MS = 650L
    }
}
