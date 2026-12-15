package com.notebringer.app.data.security

import android.view.Window
import android.view.WindowManager
import java.util.WeakHashMap

/**
 * Pure reference-counted token registry ensuring nested/overlapping locked screens never clear
 * `FLAG_SECURE` while another locked note screen remains active on the same window.
 */
class SecureWindowTokenRegistry<K> {
    private val activeTokensByKey = HashMap<K, MutableSet<String>>()

    @Synchronized
    fun acquire(key: K, token: String): Boolean {
        val set = activeTokensByKey.getOrPut(key) { LinkedHashSet() }
        set.add(token)
        return set.isNotEmpty()
    }

    @Synchronized
    fun release(key: K, token: String): Boolean {
        val set = activeTokensByKey[key] ?: return false
        set.remove(token)
        if (set.isEmpty()) {
            activeTokensByKey.remove(key)
            return true
        }
        return false
    }

    @Synchronized
    fun isSecured(key: K): Boolean = activeTokensByKey[key]?.isNotEmpty() == true
}

/**
 * Coordinates `WindowManager.LayoutParams.FLAG_SECURE` cleanly across Compose navigation transitions.
 */
object SecureWindowFlagController {
    private val activeTokensByWindow = WeakHashMap<Window, MutableSet<String>>()

    @Synchronized
    fun acquire(window: Window, token: String) {
        val set = activeTokensByWindow.getOrPut(window) { LinkedHashSet() }
        set.add(token)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Synchronized
    fun reapplyIfSecured(window: Window) {
        if (activeTokensByWindow[window]?.isNotEmpty() == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    @Synchronized
    fun release(window: Window, token: String) {
        val set = activeTokensByWindow[window] ?: return
        set.remove(token)
        if (set.isEmpty()) {
            activeTokensByWindow.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
