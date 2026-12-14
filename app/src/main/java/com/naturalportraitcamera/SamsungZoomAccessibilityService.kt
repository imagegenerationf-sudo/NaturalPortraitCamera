package com.naturalportraitcamera

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SamsungZoomAccessibilityService : AccessibilityService() {
    private var appliedForCurrentCameraSession = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != "com.sec.android.app.camera") {
            appliedForCurrentCameraSession = false
            return
        }
        if (appliedForCurrentCameraSession) return
        val root = rootInActiveWindow ?: return
        if (clickZoom2x(root)) appliedForCurrentCameraSession = true
    }

    private fun clickZoom2x(root: AccessibilityNodeInfo): Boolean {
        val candidates = listOf("2x", "2.0x", "2×", "2.0×", "2배")
        for (label in candidates) {
            val nodes = root.findAccessibilityNodeInfosByText(label)
            for (node in nodes) {
                if (!node.isVisibleToUser || !node.isEnabled) continue
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
            }
        }
        return false
    }

    override fun onInterrupt() = Unit
}
