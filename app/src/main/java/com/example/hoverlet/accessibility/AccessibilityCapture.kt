package com.example.hoverlet.accessibility

import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs

/** Native adapter for the pure capture rules. A node is never trusted after the API call. */
class AccessibilityCapture(
    private val rootProvider: () -> AccessibilityNodeInfo?,
    private val packageHint: () -> String = { "" },
    private val blockedPackages: Set<String> = emptySet(),
    private val screenHeightPx: Int = 0,
    private val scanner: AdaptiveTreeScanner = AdaptiveTreeScanner(),
) {
    data class NodeSignature(
        val packageName: String,
        val className: String,
        val viewId: String,
        val bounds: Rect,
    ) {
        // Bounds are layout state (scroll offset, keyboard resize, relayout), not node identity.
        // Two captures of the same editor after a relayout must still match, otherwise
        // SafeWriteGuard rejects writes that were valid when they were prepared. Bounds stay in
        // the value for logs and layout heuristics (captureChat uses them) but not for equality.
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is NodeSignature &&
                    other.packageName == packageName &&
                    other.className == className &&
                    other.viewId == viewId
                )

        override fun hashCode(): Int =
            31 * (31 * packageName.hashCode() + className.hashCode()) + viewId.hashCode()
    }

    data class InputCandidate(
        val node: AccessibilityNodeInfo,
        val signature: NodeSignature,
        val text: String,
        val focused: Boolean? = null,
        val visible: Boolean? = null,
        val isPassword: Boolean = false,
        val hintText: String? = null,
        val contentDescription: String? = null,
        val className: String? = null,
        val actionIds: List<Int> = emptyList(),
        val actionLabels: List<String> = emptyList(),
        val boundsTop: Int? = null,
        val boundsBottom: Int? = null,
    )

    data class NodeSnapshot(
        val index: Int,
        val parentIndex: Int?,
        val childIndices: List<Int>,
        val siblingIndex: Int,
        val depth: Int,
        val packageName: String,
        val className: String,
        val viewId: String,
        val text: String?,
        val contentDescription: String?,
        val hintText: String?,
        val bounds: Rect,
        val visible: Boolean,
        val clickable: Boolean,
        val editable: Boolean,
        val focused: Boolean,
        val selected: Boolean,
        val actionIds: List<Int>,
        val actionLabels: List<String>,
        val collectionRowCount: Int?,
        val collectionColumnCount: Int?,
        val collectionRow: Int?,
        val collectionColumn: Int?,
        val isPassword: Boolean = false,
    )

    data class StructuredTree(
        val nodes: List<NodeSnapshot>,
        val rootIndex: Int?,
        val truncated: Boolean,
        val stats: ScanStats = ScanStats(),
    )

    data class ChatCapture(
        val packageName: String,
        val lines: List<String>,
        val scannedNodes: Int,
        val tree: StructuredTree,
    ) {
        val text: String get() = lines.joinToString("\n")
    }

    data class RegionCapture(
        val texts: List<String>,
        val partialIntersectionCount: Int,
        val packageName: String,
        val stats: ScanStats = ScanStats(),
    ) {
        val text: String get() = texts.joinToString("\n")
    }

    data class WordTextCandidate(val word: String, val context: String, val bounds: Rect)
    data class ParagraphTextCandidate(val text: String, val bounds: Rect)

    /** Returns visible accessible text-node bounds for one-shot paragraph snapping. */
    fun captureParagraphCandidates(root: AccessibilityNodeInfo, requiredPackage: String): List<ParagraphTextCandidate> {
        if (requiredPackage.isBlank()) return emptyList()
        val tree = snapshotTree(root, ScanGoal.REGION_TEXT)
        val textNodes = tree.nodes.filter { node ->
            val text = CaptureRules.paragraphText(requiredPackage, node.text?.trim().orEmpty())
            node.visible && !node.editable && node.packageName == requiredPackage &&
                !node.isPassword && !CaptureRules.isBlockedPackage(node.packageName, blockedPackages) &&
                node.packageName != "com.example.hoverlet" && text.isNotEmpty() &&
                !CaptureRules.shouldIgnoreChatText(text) && node.bounds.width() > 0 && node.bounds.height() > 0
        }
        val textByIndex = textNodes.associateBy { it.index }
        val groupedIndices = mutableSetOf<Int>()
        val grouped = tree.nodes.mapNotNull { parent ->
            if (!parent.visible || parent.packageName != requiredPackage || parent.clickable ||
                parent.editable || parent.isPassword || !parent.text.isNullOrBlank()
            ) return@mapNotNull null

            val children = parent.childIndices.mapNotNull(tree.nodes::getOrNull)
            val links = children.filter { it.index !in textByIndex }
            if (links.isEmpty() || children.size - links.size < 2) return@mapNotNull null
            if (children.zipWithNext().any { (first, second) ->
                    first.bounds.bottom < second.bounds.top || second.bounds.bottom < first.bounds.top
                }
            ) return@mapNotNull null

            val parts = mutableListOf<NodeSnapshot>()
            for ((position, child) in children.withIndex()) {
                if (child.index in textByIndex) {
                    if (child.clickable || child.childIndices.isNotEmpty()) return@mapNotNull null
                    parts += child
                    continue
                }
                // Inline wrappers must overlap an adjacent text fragment and contain only text leaves.
                if (!child.visible || !child.clickable || child.editable || child.isPassword ||
                    child.packageName != requiredPackage || !child.text.isNullOrBlank() || child.childIndices.isEmpty()
                ) return@mapNotNull null
                if (listOfNotNull(children.getOrNull(position - 1), children.getOrNull(position + 1)).none {
                        it.index in textByIndex && Rect.intersects(it.bounds, child.bounds)
                    }
                ) return@mapNotNull null
                for (index in child.childIndices) {
                    val leaf = textByIndex[index] ?: return@mapNotNull null
                    if (leaf.childIndices.isNotEmpty()) return@mapNotNull null
                    parts += leaf
                }
            }
            if (parts.any { it.index in groupedIndices || !parent.bounds.contains(it.bounds) }) return@mapNotNull null

            groupedIndices.addAll(parts.map { it.index })
            val bounds = Rect(parts.first().bounds)
            parts.drop(1).forEach { bounds.union(it.bounds) }
            ParagraphTextCandidate(parts.joinToString(" ") { CaptureRules.paragraphText(requiredPackage, it.text.orEmpty().trim()) }, bounds)
        }
        val ungrouped = textNodes.filterNot { it.index in groupedIndices }
        val shadowedAncestors = mutableSetOf<Int>()
        for (leaf in ungrouped) {
            var parent = leaf.parentIndex?.let(tree.nodes::getOrNull)
            while (parent != null) {
                if (parent.index in textByIndex && parent.bounds.contains(leaf.bounds)) {
                    shadowedAncestors += parent.index
                }
                parent = parent.parentIndex?.let(tree.nodes::getOrNull)
            }
        }
        return grouped + ungrouped.filterNot { it.index in shadowedAncestors }.distinctBy { it.bounds }
            .map { node -> ParagraphTextCandidate(CaptureRules.paragraphText(requiredPackage, node.text.orEmpty().trim()), node.bounds) }
    }

    /** Returns words only when the target application supplies per-character accessibility bounds. */
    fun captureWordCandidates(root: AccessibilityNodeInfo, requiredPackage: String): List<WordTextCandidate> {
        if (Build.VERSION.SDK_INT < 26 || requiredPackage.isBlank()) return emptyList()
        val scan = scanner.scan(root, ScanGoal.REGION_TEXT, retainAll = true)
        lastTraversalStats = scan.stats.toTraversalStats()
        val candidates = ArrayList<WordTextCandidate>()
        try {
            for ((index, node) in scan.retainedNodes) {
                val snapshot = scan.tree.nodes.getOrNull(index) ?: continue
                val text = snapshot.text?.takeIf(String::isNotBlank) ?: continue
                if (!snapshot.visible || snapshot.editable || snapshot.packageName != requiredPackage ||
                    snapshot.isPassword || CaptureRules.isBlockedPackage(snapshot.packageName, blockedPackages) ||
                    snapshot.packageName == "com.example.hoverlet" || CaptureRules.shouldIgnoreChatText(text)
                ) continue
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
                    putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, text.length)
                }
                val locations = runCatching {
                    if (!node.refreshWithExtraData(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, args)) null
                    else node.extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)
                        ?.map { it as? RectF }
                }.getOrNull() ?: continue
                if (locations.size < text.length) continue
                val words = Regex("\\S+").findAll(text).toList()
                // A text-box rectangle repeated for every character cannot locate individual words.
                if (words.size > 1 && locations.asSequence().take(text.length)
                        .filterNotNull().filterNot { it.isEmpty }.distinct().take(2).count() < 2
                ) continue
                words.forEach { match ->
                    val wordBounds = RectF()
                    var foundBounds = false
                    for (offset in match.range) {
                        val charBounds = locations.getOrNull(offset) ?: continue
                        if (charBounds.isEmpty) continue
                        if (!foundBounds) { wordBounds.set(charBounds); foundBounds = true } else wordBounds.union(charBounds)
                    }
                    if (!foundBounds || wordBounds.isEmpty) return@forEach
                    val contextStart = maxOf(0, text.substring(0, match.range.first).lastIndexOfAny(charArrayOf('.', '!', '?', '\n', '。', '！', '？')) + 1)
                    val tail = text.substring(match.range.last + 1)
                    val contextEnd = match.range.last + 1 + (tail.indexOfAny(charArrayOf('.', '!', '?', '\n', '。', '！', '？'))
                        .takeIf { it >= 0 } ?: tail.length)
                    candidates += WordTextCandidate(
                        word = match.value,
                        context = text.substring(contextStart, contextEnd).trim(),
                        bounds = Rect(wordBounds.left.toInt(), wordBounds.top.toInt(), wordBounds.right.toInt(), wordBounds.bottom.toInt()),
                    )
                }
            }
        } finally {
            scan.retainedNodes.forEach { (_, node) -> if (node !== root) runCatching { node.recycle() } }
        }
        return candidates
    }

    fun captureRegion(
        region: Rect,
        requiredPackage: String? = packageHint(),
        root: AccessibilityNodeInfo? = null,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): RegionCapture {
        val tree = if (root != null) snapshotTree(root, ScanGoal.REGION_TEXT, cancellation)
        else snapshotTree(goal = ScanGoal.REGION_TEXT, cancellation = cancellation)
        val selectedPackage = requiredPackage?.takeIf { it.isNotBlank() }
            ?: tree.nodes.firstOrNull { it.visible && it.packageName.isNotBlank() && it.packageName != "com.example.hoverlet" }?.packageName.orEmpty()
        val candidates = tree.nodes.map { node ->
            RegionTextCandidate(
                text = node.text?.trim().orEmpty(),
                bounds = IntRect(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom),
                visible = node.visible && node.packageName == selectedPackage,
                editable = node.editable,
                blocked = CaptureRules.isBlockedPackage(node.packageName, blockedPackages) ||
                    node.packageName == "com.example.hoverlet" || CaptureRules.shouldIgnoreChatText(node.text?.trim().orEmpty()),
                traversalOrder = node.index,
            )
        }
        val result = RegionTextSelection.select(IntRect(region.left, region.top, region.right, region.bottom), candidates)
        val limited = RegionTextSelection.limit(result)
        val visibleCandidates = tree.nodes.count { it.visible && it.packageName == selectedPackage }
        val samePackageText = tree.nodes.count { it.text?.isNotBlank() == true && it.packageName == selectedPackage }
        android.util.Log.d(
            "HoverletCapture",
            "region rootType=${tree.nodes.firstOrNull()?.className.orEmpty()} rootValid=${tree.nodes.firstOrNull()?.let { it.packageName.isNotBlank() && !CaptureRules.isBlockedPackage(it.packageName) && it.packageName != "com.example.hoverlet" } == true} nodes=${tree.nodes.size} visible=$visibleCandidates samePackageText=$samePackageText intersected=${result.texts.size} partial=${result.partialIntersectionCount} selected=${limited.texts.size} stop=${tree.stats.termination.name} ms=${tree.stats.elapsedMs}",
        )
        return RegionCapture(limited.texts, result.partialIntersectionCount, selectedPackage, tree.stats)
    }

    data class TraversalStats(
        val nodeCount: Int,
        val maxDepth: Int,
        val textNodeCount: Int,
        val truncated: Boolean = false,
        val editableNodeCount: Int = 0,
        val elapsedMs: Long = 0L,
        val termination: ScanTermination = ScanTermination.COMPLETED,
    )

    /** Count-only diagnostic snapshot: node text itself is never copied, retained, or returned. */
    data class DiagnosticSummary(
        val rootAccessible: Boolean,
        val rootPackage: String?,
        val editableInputCount: Int,
        val focusedInputCount: Int,
        val textNodeCount: Int,
        val characterCount: Int,
        val truncated: Boolean,
        val stats: ScanStats = ScanStats(),
        val failureReason: CaptureFailureReason? = null,
    )

    fun diagnosticSummary(): DiagnosticSummary {
        val root = rootProvider() ?: return DiagnosticSummary(
            false, null, 0, 0, 0, 0, false,
            ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE),
            CaptureFailureReason.WINDOW_UNRESOLVED,
        )
        return try {
            diagnosticSummary(root)
        } finally {
            runCatching { root.recycle() }
        }
    }

    /** Summarizes a borrowed root; callers retain ownership of the supplied node. */
    fun diagnosticSummary(root: AccessibilityNodeInfo?): DiagnosticSummary {
        if (root == null) {
            return DiagnosticSummary(
                false, null, 0, 0, 0, 0, false,
                ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE),
                CaptureFailureReason.WINDOW_UNRESOLVED,
            )
        }
        val rootPackage = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
        if (rootPackage.isBlank() || rootPackage == "com.example.hoverlet") {
            return DiagnosticSummary(
                false, rootPackage.takeIf(String::isNotBlank), 0, 0, 0, 0, false,
                ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE),
                CaptureFailureReason.WINDOW_UNRESOLVED,
            )
        }
        val scan = scanner.scan(root, ScanGoal.DIAGNOSTICS)
        var focusedInputs = 0
        var editableInputs = 0
        var textNodes = 0
        var characters = 0
        for (node in scan.tree.nodes) {
            if (node.packageName != rootPackage) continue
            if (node.editable) {
                editableInputs++
                if (node.focused) focusedInputs++
            }
            if (!node.text.isNullOrBlank()) {
                textNodes++
                characters += node.text.length
            }
        }
        val failure = when {
            scan.stats.termination == ScanTermination.ROOT_UNAVAILABLE -> CaptureFailureReason.WINDOW_UNRESOLVED
            scan.stats.termination == ScanTermination.DEPTH_LIMIT -> CaptureFailureReason.DEPTH_LIMIT
            scan.stats.termination == ScanTermination.NODE_LIMIT -> CaptureFailureReason.NODE_LIMIT
            scan.stats.termination == ScanTermination.HARD_BUDGET || scan.stats.termination == ScanTermination.SOFT_BUDGET ->
                CaptureFailureReason.TIME_BUDGET
            scan.stats.termination == ScanTermination.CANCELLED -> CaptureFailureReason.CANCELLED
            scan.stats.termination == ScanTermination.WINDOW_CHANGED -> CaptureFailureReason.WINDOW_CHANGED
            else -> null
        }
        lastTraversalStats = scan.stats.toTraversalStats()
        return DiagnosticSummary(
            rootAccessible = true,
            rootPackage = rootPackage,
            editableInputCount = editableInputs,
            focusedInputCount = focusedInputs,
            textNodeCount = textNodes,
            characterCount = characters,
            truncated = scan.stats.truncated,
            stats = scan.stats,
            failureReason = failure,
        )
    }

    private fun ScanStats.toTraversalStats() = TraversalStats(
        nodeCount = nodes,
        maxDepth = depth,
        textNodeCount = textNodes,
        truncated = truncated,
        editableNodeCount = editableNodes,
        elapsedMs = elapsedMs,
        termination = termination,
    )

    @Volatile
    var lastTraversalStats: TraversalStats = TraversalStats(0, 0, 0)
        private set

    fun inputCandidates(): List<InputCandidate> {
        val root = rootProvider() ?: return inputCandidates(null)
        val candidates = inputCandidates(root)
        if (candidates.none { it.node === root }) runCatching { root.recycle() }
        return candidates
    }

    data class ScanWithInputs(
        val tree: StructuredTree,
        val candidates: List<InputCandidate>,
        val stats: ScanStats,
    )

    /**
     * One traversal that both snapshots the tree and returns usable editor candidates (caller owns
     * returned candidate nodes). Used by Reply/scene reading so input and context never come from
     * two different scans.
     */
    fun scanWithInputs(root: AccessibilityNodeInfo, goal: ScanGoal): ScanWithInputs {
        val hint = packageHint()
        val scan = scanner.scan(root, goal, retainEditable = true)
        lastTraversalStats = scan.stats.toTraversalStats()
        val retainedByIndex = scan.retainedNodes.toMap()
        val kept = Collections.newSetFromMap(IdentityHashMap<AccessibilityNodeInfo, Boolean>())
        try {
            if (scan.stats.truncated) return ScanWithInputs(scan.tree, emptyList(), scan.stats)
            val discovered = scan.tree.nodes.filter { node ->
                node.editable && !node.isPassword && node.visible && !CaptureRules.isBlockedPackage(node.packageName, blockedPackages) &&
                    node.packageName != "com.example.hoverlet" && node.packageName.isNotBlank() && node.index in retainedByIndex
            }
            val matching = discovered.filter { hint.isBlank() || it.packageName == hint }
            val nodes = matching.ifEmpty {
                val packages = discovered.map { it.packageName }.distinct()
                if (packages.size == 1) discovered else emptyList()
            }
            val candidates = nodes.mapNotNull { snapshot ->
                val node = retainedByIndex[snapshot.index] ?: return@mapNotNull null
                if (node in kept) return@mapNotNull null
                val candidate = runCatching {
                    val text = if (runCatching { node.isShowingHintText }.getOrDefault(false)) ""
                    else runCatching { node.text?.toString() }.getOrNull().orEmpty()
                    InputCandidate(
                        node = node,
                        signature = signature(node),
                        text = text,
                        focused = snapshot.focused,
                        visible = snapshot.visible,
                        isPassword = snapshot.isPassword,
                        hintText = snapshot.hintText,
                        contentDescription = snapshot.contentDescription,
                        className = snapshot.className,
                        actionIds = snapshot.actionIds,
                        actionLabels = snapshot.actionLabels,
                        boundsTop = snapshot.bounds.top,
                        boundsBottom = snapshot.bounds.bottom,
                    )
                }.getOrNull()
                if (candidate == null) return@mapNotNull null
                kept.add(node)
                candidate
            }
            return ScanWithInputs(scan.tree, candidates, scan.stats)
        } finally {
            for ((_, node) in scan.retainedNodes) {
                if (node !== root && kept.add(node)) runCatching { node.recycle() }
            }
        }
    }

    /** Builds a chat capture from an already captured tree (no second traversal). */
    fun chatCaptureFromTree(
        tree: StructuredTree,
        input: AccessibilityNodeInfo? = null,
        requiredPackage: String? = null,
        maxLines: Int = 80,
        maxCharacters: Int = 6000,
    ): ChatCapture {
        val inputSignature = input?.let(::signature)
        val grouped = linkedMapOf<String, MutableList<LocatedText>>()
        for (node in tree.nodes) {
            val p = node.packageName
            val text = node.text?.trim().orEmpty()
            if (CaptureRules.isBlockedPackage(p, blockedPackages) ||
                (requiredPackage != null && p != requiredPackage) ||
                !node.visible || node.editable || (inputSignature != null && p == inputSignature.packageName && node.className == inputSignature.className && node.viewId == inputSignature.viewId)
            ) continue
            if (CaptureRules.shouldIgnoreChatText(text)) continue
            val bounds = node.bounds
            if (bounds.bottom <= bounds.top || bounds.right <= bounds.left) continue
            if (input != null && p == inputSignature!!.packageName && bounds.top >= inputSignature.bounds.top) continue
            grouped.getOrPut(p) { mutableListOf() }.add(LocatedText(text, bounds))
        }
        val selectedPackage = requiredPackage ?: grouped.maxByOrNull { (_, values) -> values.sumOf { it.text.length + 8 } }?.key.orEmpty()
        val rows = grouped[selectedPackage].orEmpty()
            .sortedWith(compareBy<LocatedText> { it.bounds.top }.thenBy { it.bounds.left })
        val deduped = rows.fold(mutableListOf<LocatedText>()) { acc, row ->
            if (acc.none { it.text == row.text && abs(it.bounds.top - row.bounds.top) < 16 }) acc += row
            acc
        }
        return ChatCapture(selectedPackage, CaptureRules.limitLines(deduped.map { it.text }, maxLines, maxCharacters), tree.nodes.size, tree)
    }

    data class LiveScanResult(val nodes: List<AccessibilityNodeInfo>, val stats: ScanStats)

    /** Live-node traversal for validation/write paths; caller recycles every returned node. */
    fun scanLiveNodes(
        root: AccessibilityNodeInfo?,
        goal: ScanGoal = ScanGoal.DIAGNOSTICS,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): LiveScanResult {
        val live = scanner.scanLiveNodes(root, goal, cancellation)
        return LiveScanResult(live.nodes, live.stats)
    }

    /** Traverses a borrowed root and transfers ownership of returned candidate nodes to the caller. */
    fun inputCandidates(root: AccessibilityNodeInfo?): List<InputCandidate> {
        if (root == null) return emptyList()
        return scanWithInputs(root, ScanGoal.EDITOR).candidates
    }

    fun findInput(): InputCandidate? = selectInput(inputCandidates())

    fun selectInput(candidates: List<InputCandidate>): InputCandidate? =
        when (val resolution = EditorClassifier.classify(candidates.map { candidate ->
            val node = candidate.node
            EditorClassifier.Candidate(
                signatureKey = "${candidate.signature.packageName}|${candidate.signature.className}|${candidate.signature.viewId}",
                focused = candidate.focused ?: runCatching { node.isFocused }.getOrDefault(false),
                editable = true,
                visible = candidate.visible ?: runCatching { node.isVisibleToUser }.getOrDefault(false),
                password = candidate.isPassword || runCatching { node.isPassword }.getOrDefault(false),
                text = candidate.text,
                hintText = candidate.hintText ?: runCatching { if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null }.getOrNull(),
                contentDescription = candidate.contentDescription ?: runCatching { node.contentDescription?.toString() }.getOrNull(),
                className = candidate.className ?: runCatching { node.className?.toString().orEmpty() }.getOrDefault(""),
                actionIds = candidate.actionIds.ifEmpty { runCatching { node.actionList.map { it.id } }.getOrDefault(emptyList()) },
                actionLabels = candidate.actionLabels.ifEmpty { runCatching { node.actionList.mapNotNull { it.label?.toString() } }.getOrDefault(emptyList()) },
            )
        })) {
            is EditorClassifier.Resolution.Selected -> candidates.getOrNull(resolution.index)
            EditorClassifier.Resolution.Ambiguous, EditorClassifier.Resolution.None -> null
        }

    fun captureChat(
        input: AccessibilityNodeInfo? = null,
        requiredPackage: String? = null,
        maxLines: Int = 80,
        maxCharacters: Int = 6000,
        root: AccessibilityNodeInfo? = null,
    ): ChatCapture {
        val acquiredRoot = root ?: rootProvider()
        val tree = try {
            snapshotTree(acquiredRoot, ScanGoal.REPLY_CONTEXT)
        } finally {
            if (acquiredRoot !== input && acquiredRoot !== root) runCatching { acquiredRoot?.recycle() }
        }
        return chatCaptureFromTree(tree, input, requiredPackage, maxLines, maxCharacters)
    }

    fun snapshotTree(
        goal: ScanGoal = ScanGoal.DIAGNOSTICS,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): StructuredTree {
        val root = rootProvider()
        if (root == null) {
            lastTraversalStats = TraversalStats(0, 0, 0)
            return StructuredTree(emptyList(), null, truncated = false, stats = ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE))
        }
        return try {
            snapshotTree(root, goal, cancellation)
        } finally {
            runCatching { root.recycle() }
        }
    }

    /** Snapshots a borrowed root; callers retain ownership of the supplied node. */
    fun snapshotTree(
        root: AccessibilityNodeInfo?,
        goal: ScanGoal = ScanGoal.DIAGNOSTICS,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): StructuredTree {
        if (root == null) {
            lastTraversalStats = TraversalStats(0, 0, 0)
            return StructuredTree(emptyList(), null, truncated = false, stats = ScanStats(termination = ScanTermination.ROOT_UNAVAILABLE))
        }
        val scan = scanner.scan(root, goal, cancellation)
        lastTraversalStats = scan.stats.toTraversalStats()
        return scan.tree
    }

    fun signatureMatches(node: AccessibilityNodeInfo, expected: NodeSignature): Boolean = signature(node) == expected

    fun isUsableEditor(node: AccessibilityNodeInfo): Boolean {
        val p = packageName(node)
        if (CaptureRules.isBlockedPackage(p, blockedPackages) || p == "com.example.hoverlet" || node.isPassword || !node.isVisibleToUser) return false
        val editable = runCatching { node.isEditable }.getOrDefault(false)
        val canSetText = runCatching {
            node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id }
        }.getOrDefault(false)
        // Compose may expose a real nested editor as non-editable; ACTION_SET_TEXT is
        // the reliable accessibility signal for those nodes. Class names alone also
        // match read-only TextFields, so they must not make a node an input target.
        val structuralEditor = editable || canSetText
        // Placeholder text is provider- and locale-specific. Keep structurally editable empty
        // fields as targets; captureSceneText decides whether their current text is user input.
        return structuralEditor
    }

    private fun candidate(node: AccessibilityNodeInfo): InputCandidate {
        val text = if (runCatching { node.isShowingHintText }.getOrDefault(false)) "" else node.text?.toString().orEmpty()
        return InputCandidate(node, signature(node), text)
    }

    private fun signature(node: AccessibilityNodeInfo): NodeSignature {
        val bounds = Rect().also(node::getBoundsInScreen)
        return NodeSignature(packageName(node), node.className?.toString().orEmpty(), node.viewIdResourceName.orEmpty(), Rect(bounds))
    }

    private fun packageName(node: AccessibilityNodeInfo) = node.packageName?.toString().orEmpty()
    private fun screenHeight() = screenHeightPx

    private data class LocatedText(val text: String, val bounds: Rect)
}
