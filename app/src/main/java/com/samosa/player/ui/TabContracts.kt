package com.samosa.player.ui

/** Tab fragment that reacts when media permissions are granted or revoked. */
interface PermissionAware {
    fun onPermissionsChanged()
}

/** Tab fragment that can reload its data on demand (Refresh action). */
interface ReloadableTab {
    fun reload()
}

/** Fragment that supports selection mode hosted by MainActivity's selection bar. */
interface SelectionHost {
    fun startSelection()
}
