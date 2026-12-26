package com.example.hoverlet.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Single-pass, budgeted snapshot traversal shared by every capture feature.
 *
 * The scanner visits each node at most once, applies cooperative deadlines between node visits
 * (never interrupting an in-flight binder call), and records why it stopped. Callers still own the
 * supplied root node; every child node acquired here is recycled before returning.
 */
class AdaptiveTreeScanner(
    private val budget: ScanBudget = ScanBudgets.DEFAULT,
    private val clock: ScanClock = ScanClock.Realtime,
) {
    fun scan(
        root: AccessibilityNodeInfo?,
        goal: ScanGoal = ScanGoal.DIAGNOSTICS,
        cancellation: ScanCancellation = ScanCancellation.None,
        retainEditable: Boolean = false,
        retainAll: Boolean = false,
    ): Result {
        if (root == null) {
            val stats = ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE)
            return Result(
                tree = AccessibilityCapture.StructuredTree(emptyList(), null, truncated = false, stats = stats),
                stats = stats,
            )
        }
        val budgetTracker = ScanClockBudget(budget, clock, cancellation)
        val snapshots = ArrayList<AccessibilityCapture.NodeSnapshot>(minOf(budget.maxNodes, 256))
        val retained = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        val retainedIdentity = Collections.newSetFromMap(IdentityHashMap<AccessibilityNodeInfo, Boolean>())
        var deepest = 0
        var textNodes = 0
        var editableNodes = 0
        var termination: ScanTermination? = null
        var stoppedEarly = false
        var focusedEditorSeen = false
        var visibleContentSeen = 0

        fun policyState(visited: Int, nextDepth: Int): ScanPolicy.State = ScanPolicy.State(
            visitedNodes = visited,
            nextDepth = nextDepth,
            focusedEditorSeen = focusedEditorSeen,
            visibleContentSeen = visibleContentSeen,
            elapsedMs = budgetTracker.elapsedMs(),
            cancelled = cancellation.isCancelled(),
        )

        fun preVisit(visited: Int, nextDepth: Int): ScanTermination? {
            budgetTracker.checkBeforeVisit(visited, nextDepth)?.let { return it }
            return ScanPolicy.preVisitTermination(budget, policyState(visited, nextDepth))
        }

        fun visit(node: AccessibilityNodeInfo, parent: Int?, sibling: Int, depth: Int): Int? {
            if (termination != null) return null
            preVisit(snapshots.size, depth)?.let { termination = it; return null }
            if (ScanPolicy.shouldStopForSoftBudget(goal, budget, policyState(snapshots.size, depth))) {
                termination = ScanTermination.SOFT_BUDGET
                return null
            }
            val index = snapshots.size
            val packageName = runCatching { node.packageName?.toString().orEmpty() }.getOrDefault("")
            val className = runCatching { node.className?.toString().orEmpty() }.getOrDefault("")
            val viewId = runCatching { node.viewIdResourceName.orEmpty() }.getOrDefault("")
            val rawText = runCatching { node.text?.toString() }.getOrNull()?.takeIf(String::isNotBlank)
            val contentDescription = runCatching { node.contentDescription?.toString()?.takeIf(String::isNotBlank) }.getOrNull()
            val hintText = if (android.os.Build.VERSION.SDK_INT >= 26) {
                runCatching { node.hintText?.toString()?.takeIf(String::isNotBlank) }.getOrNull()
            } else null
            val bounds = Rect().also { runCatching { node.getBoundsInScreen(it) } }
            val actionList = runCatching { node.actionList }.getOrDefault(emptyList())
            val actions = actionList.map { it.id }
            val collection = runCatching { node.collectionInfo }.getOrNull()
            val item = runCatching { node.collectionItemInfo }.getOrNull()
            val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            val editable = runCatching { node.isEditable }.getOrDefault(false) ||
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id in actions
            val focused = runCatching { node.isFocused }.getOrDefault(false)
            val password = runCatching { node.isPassword }.getOrDefault(false)
            if (rawText != null) textNodes++
            if (editable) {
                editableNodes++
                if (focused) focusedEditorSeen = true
            }
            if (visible && rawText != null && !editable) visibleContentSeen++
            deepest = maxOf(deepest, depth)
            snapshots += AccessibilityCapture.NodeSnapshot(
                index = index,
                parentIndex = parent,
                childIndices = emptyList(),
                siblingIndex = sibling,
                depth = depth,
                packageName = packageName,
                className = className,
                viewId = viewId,
                text = rawText,
                contentDescription = contentDescription,
                hintText = hintText,
                bounds = bounds,
                visible = visible,
                clickable = runCatching { node.isClickable }.getOrDefault(false),
                editable = editable,
                focused = focused,
                selected = runCatching { node.isSelected }.getOrDefault(false),
                actionIds = actions,
                actionLabels = actionList.mapNotNull {
                    runCatching { it.label?.toString()?.takeIf(String::isNotBlank) }.getOrNull()
                },
                collectionRowCount = runCatching { collection?.rowCount }.getOrNull(),
                collectionColumnCount = runCatching { collection?.columnCount }.getOrNull(),
                collectionRow = runCatching { item?.rowIndex }.getOrNull(),
                collectionColumn = runCatching { item?.columnIndex }.getOrNull(),
                isPassword = password,
            )
            if (retainAll || (retainEditable && editable)) {
                retained += index to node
                retainedIdentity.add(node)
            }
            if (ScanPolicy.shouldStopEarly(goal, policyState(snapshots.size, depth + 1))) {
                stoppedEarly = true
                return index
            }
            val childCount = runCatching { node.childCount }.getOrDefault(0)
            if (childCount > 0 && depth >= budget.maxDepth) {
                termination = ScanTermination.DEPTH_LIMIT
                return index
            }
            val children = ArrayList<Int>(childCount)
            for (childIndex in 0 until childCount) {
                if (termination != null || stoppedEarly) break
                preVisit(snapshots.size, depth + 1)?.let { termination = it; break }
                if (ScanPolicy.shouldStopForSoftBudget(goal, budget, policyState(snapshots.size, depth + 1))) {
                    termination = ScanTermination.SOFT_BUDGET
                    break
                }
                val child = runCatching { node.getChild(childIndex) }.getOrNull() ?: continue
                try {
                    visit(child, index, childIndex, depth + 1)?.let { children += it }
                } finally {
                    val childRetained = child in retainedIdentity || child === root
                    if (!childRetained) runCatching { child.recycle() }
                }
            }
            snapshots[index] = snapshots[index].copy(childIndices = children.toList())
            return index
        }

        val rootIndex = visit(root, null, 0, 0)
        val finalTermination = termination ?: ScanTermination.COMPLETED
        val stats = ScanStats(
            depth = deepest,
            nodes = snapshots.size,
            textNodes = textNodes,
            editableNodes = editableNodes,
            elapsedMs = budgetTracker.elapsedMs(),
            termination = finalTermination,
        )
        return Result(
            tree = AccessibilityCapture.StructuredTree(snapshots.toList(), rootIndex, finalTermination.isTruncated, stats = stats),
            stats = stats,
            retainedNodes = retained,
        )
    }

    data class LiveScan(
        val nodes: List<AccessibilityNodeInfo>,
        val stats: ScanStats,
    )

    /** Live-node traversal for validation/write paths; caller recycles every returned node. */
    fun scanLiveNodes(
        root: AccessibilityNodeInfo?,
        goal: ScanGoal = ScanGoal.DIAGNOSTICS,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): LiveScan {
        if (root == null) return LiveScan(emptyList(), ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE))
        val result = scan(root, goal, cancellation, retainAll = true)
        // The root itself is borrowed; only include nodes acquired through getChild, plus the root when
        // the caller architecture expects it in the node list (existing callers recycle root separately).
        val nodes = result.retainedNodes.map { it.second }.filter { it !== root }
        return LiveScan(nodes, result.stats)
    }

    data class Result(
        val tree: AccessibilityCapture.StructuredTree,
        val stats: ScanStats,
        /** Nodes intentionally handed to the caller; the caller must recycle them. Empty in snapshot-only scans. */
        val retainedNodes: List<Pair<Int, AccessibilityNodeInfo>> = emptyList(),
    )
}
