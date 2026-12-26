package com.example.hoverlet.accessibility

/** Pure state checks that must pass immediately before AccessibilityNodeInfo.setText. */
object SafeWriteGuard {
    data class Snapshot(
        val node: AccessibilityCapture.NodeSignature,
        val packageName: String,
        val originalText: String,
        val replyContext: String? = null,
    )

    fun canFill(
        snapshot: Snapshot,
        currentNode: AccessibilityCapture.NodeSignature?,
        currentText: String?,
        currentReplyContext: String? = null,
        cancelled: Boolean,
    ): Boolean {
        if (cancelled || currentNode == null || currentText == null) return false
        if (currentNode != snapshot.node || currentNode.packageName != snapshot.packageName) return false
        if (currentText != snapshot.originalText) return false
        if (snapshot.replyContext != null && currentReplyContext != snapshot.replyContext) return false
        return true
    }

    fun canUndo(
        snapshot: Snapshot,
        currentNode: AccessibilityCapture.NodeSignature?,
        currentText: String?,
        generatedText: String,
        currentReplyContext: String? = null,
    ): Boolean {
        if (currentNode == null || currentText != generatedText) return false
        if (currentNode != snapshot.node || currentNode.packageName != snapshot.packageName) return false
        if (snapshot.replyContext != null && currentReplyContext != snapshot.replyContext) return false
        return true
    }
}
