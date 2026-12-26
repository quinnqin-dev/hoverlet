package com.example.hoverlet.accessibility

/** Evidence is reported only when the accessibility tree itself supports it. */
enum class ReplyEvidence { STRUCTURAL_CONVERSATION, COLLECTION_ORDER, SIBLING_ORDER, MESSAGE_CONTAINER, SENDER_UNKNOWN, QUOTE_UNKNOWN }
enum class ReplyUnresolvedReason { MULTIPLE_REPLY_TARGETS, TARGET_NOT_IDENTIFIABLE }
enum class MissingReplyContextReason { NO_ACCESSIBLE_CONVERSATION_CONTENT, TREE_EMPTY, CONTENT_NOT_STRUCTURALLY_GROUPED }
enum class CaptureFailureReason {
    NO_INPUT, AMBIGUOUS_INPUT, NO_CHAT_CONTEXT,
    WINDOW_UNRESOLVED, AMBIGUOUS_WINDOW, ROOT_UNAVAILABLE,
    DEPTH_LIMIT, NODE_LIMIT, TIME_BUDGET, CANCELLED, WINDOW_CHANGED;

    companion object {
        fun forInputResolution(candidateCount: Int, resolved: Boolean): CaptureFailureReason? = when {
            candidateCount <= 0 -> NO_INPUT
            !resolved -> AMBIGUOUS_INPUT
            else -> null
        }

        fun fromTermination(termination: ScanTermination): CaptureFailureReason? = when (termination) {
            ScanTermination.ROOT_UNAVAILABLE -> ROOT_UNAVAILABLE
            ScanTermination.DEPTH_LIMIT -> DEPTH_LIMIT
            ScanTermination.NODE_LIMIT -> NODE_LIMIT
            ScanTermination.HARD_BUDGET, ScanTermination.SOFT_BUDGET -> TIME_BUDGET
            ScanTermination.CANCELLED -> CANCELLED
            ScanTermination.WINDOW_CHANGED -> WINDOW_CHANGED
            ScanTermination.COMPLETED -> null
        }
    }
}

data class ReplyMessage(
    val text: String,
    val nodeIndex: Int,
    val sender: ChatSenderEvidence = ChatSenderEvidence.UNKNOWN,
    val evidence: Set<ReplyEvidence> = emptySet(),
    val quotedText: String? = null,
    val bounds: IntRect? = null,
)

data class ReplyContext(
    val text: String,
    val sceneHint: ReplySceneEvidence? = null,
    val messages: List<ReplyMessage>,
    val quotedTarget: String? = null,
    val unresolvedReason: ReplyUnresolvedReason? = null,
    val missingContextReason: MissingReplyContextReason? = null,
    val evidence: Set<ReplyEvidence> = emptySet(),
)

/** Resolver over one captured tree; message grouping uses hierarchy and collection metadata, never coordinates. */
object ReplyContextResolver {
    private data class Entry(
        val node: AccessibilityCapture.NodeSnapshot,
        val text: String,
        val ownerIndex: Int,
        val collectionOrder: Boolean,
        val collectionRow: Int?,
        val collectionColumn: Int?,
    )

    fun resolve(
        tree: AccessibilityCapture.StructuredTree,
        targetPackage: String? = null,
        blockedPackages: Set<String> = emptySet(),
        ownPackages: Set<String> = emptySet(),
        maxLines: Int = 80,
        maxCharacters: Int = 6000,
    ): ReplyContext {
        if (tree.truncated) {
            return ReplyContext(
                "",
                messages = emptyList(),
                missingContextReason = MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED,
            )
        }
        val nodes = tree.nodes.associateBy { it.index }
        fun cleanText(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }
        fun insideExcludedSubtree(node: AccessibilityCapture.NodeSnapshot): Boolean {
            var parent = node.parentIndex
            while (parent != null) {
                val ancestor = nodes[parent] ?: break
                if (ancestor.editable || !ancestor.visible ||
                    CaptureRules.isBlockedPackage(ancestor.packageName, blockedPackages) || ancestor.packageName in ownPackages
                ) return true
                parent = ancestor.parentIndex
            }
            return false
        }

        val candidates = tree.nodes.asSequence()
            .filter { node ->
                node.visible && !node.editable &&
                    !CaptureRules.isBlockedPackage(node.packageName, blockedPackages) &&
                    node.packageName !in ownPackages && !insideExcludedSubtree(node) &&
                    (targetPackage == null || node.packageName == targetPackage) &&
                    !CaptureRules.shouldIgnoreChatText(cleanText(node.text).orEmpty()) &&
                    cleanText(node.text) != null
            }
            .mapNotNull { node -> cleanText(node.text)?.let { node to it } }
            .toList()
        if (candidates.isEmpty()) {
            val reason = when {
                tree.nodes.isEmpty() -> MissingReplyContextReason.TREE_EMPTY
                else -> MissingReplyContextReason.NO_ACCESSIBLE_CONVERSATION_CONTENT
            }
            return ReplyContext("", messages = emptyList(), missingContextReason = reason)
        }

        // Build structural metadata from the captured child lists, not coordinates. A node is
        // "content-bearing" when its subtree contains at least one eligible text leaf.
        val candidateByIndex = candidates.associateBy { it.first.index }
        val contentBearing = HashSet<Int>()
        fun markContentBearing(index: Int): Boolean {
            val node = nodes[index] ?: return false
            var hasContent = candidateByIndex.containsKey(index)
            node.childIndices.forEach { child -> if (markContentBearing(child)) hasContent = true }
            if (hasContent) contentBearing += index
            return hasContent
        }
        tree.nodes.firstOrNull { it.parentIndex == null }?.let { markContentBearing(it.index) }
        val contentBearingChildren = HashMap<Int, Int>()
        contentBearing.forEach { index ->
            val parent = nodes[index]?.parentIndex ?: return@forEach
            contentBearingChildren[parent] = (contentBearingChildren[parent] ?: 0) + 1
        }

        fun nearestCollectionAncestor(node: AccessibilityCapture.NodeSnapshot): AccessibilityCapture.NodeSnapshot? {
            var current: AccessibilityCapture.NodeSnapshot? = node
            while (current != null) {
                if (current.collectionRow != null || current.collectionColumn != null) return current
                current = current.parentIndex?.let(nodes::get)
            }
            return null
        }

        fun ownerFor(node: AccessibilityCapture.NodeSnapshot): AccessibilityCapture.NodeSnapshot? {
            val collectionOwner = nearestCollectionAncestor(node)
            if (collectionOwner != null) return collectionOwner
            // A collection item is already a reliable container. Otherwise select the nearest
            // wrapper whose parent has multiple content-bearing children. If text leaves are
            // direct root children, preserve them as individual ordered messages; ordinary root
            // labels remain weak evidence and are handled by the structural grouping check below.
            var current = node
            while (true) {
                val parent = current.parentIndex?.let(nodes::get) ?: return current.takeIf { it.parentIndex != null }
                val grandparent = parent.parentIndex?.let(nodes::get)
                if (grandparent != null && (contentBearingChildren[grandparent.index] ?: 0) >= 2) return parent
                if (parent.parentIndex == null) return current.takeIf { it.clickable }
                current = parent
            }
        }

        val entries = candidates.mapNotNull { (node, text) ->
            val owner = ownerFor(node) ?: return@mapNotNull null
            val collectionAncestor = nearestCollectionAncestor(node)
            // Direct root-level leaves remain eligible as separate messages when there are
            // multiple siblings; common navigation labels are removed by the UI text filter.
            Entry(
                node = node,
                text = text,
                ownerIndex = owner.index,
                collectionOrder = collectionAncestor != null,
                collectionRow = collectionAncestor?.collectionRow ?: owner.collectionRow,
                collectionColumn = collectionAncestor?.collectionColumn ?: owner.collectionColumn,
            )
        }.sortedWith(
            compareBy<Entry> { it.collectionRow ?: Int.MAX_VALUE }
                .thenBy { it.collectionColumn ?: Int.MAX_VALUE }
                .thenBy { it.node.index },
        )
        if (entries.isEmpty()) {
            return ReplyContext(
                "",
                messages = emptyList(),
                missingContextReason = MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED,
            )
        }

        val grouped = entries.groupBy { it.ownerIndex }
        val hasCollectionOrder = entries.any { it.collectionOrder }
        val hasSiblingStructure = grouped.size >= 2
        val hasSingleMessageContainer = grouped.size == 1 && grouped.keys.any { ownerIndex ->
            val owner = nodes[ownerIndex]
            owner?.clickable == true && owner.parentIndex?.let(nodes::get)?.childIndices?.count { child -> contentBearing.contains(child) }?.let { it >= 1 } == true
        }
        if (!hasCollectionOrder && !hasSiblingStructure && !hasSingleMessageContainer) {
            return ReplyContext(
                "",
                messages = emptyList(),
                missingContextReason = MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED,
            )
        }

        // Keep the structural owner order, using collection metadata when present and captured
        // pre-order otherwise. Each owner becomes one message; multiple text leaves inside one
        // owner (for example a name and body in a message wrapper) stay together in tree order.
        val orderedOwners = grouped.entries.sortedWith(
            compareBy<Map.Entry<Int, List<Entry>>> { entry ->
                entry.value.mapNotNull { it.collectionRow }.minOrNull() ?: Int.MAX_VALUE
            }.thenBy { entry ->
                entry.value.mapNotNull { it.collectionColumn }.minOrNull() ?: Int.MAX_VALUE
            }.thenBy { entry -> entry.key },
        )
        val messageTexts = orderedOwners.map { (_, group) ->
            val uniqueTexts = group.fold(mutableListOf<String>()) { acc, entry ->
                if (acc.none { it == entry.text }) acc += entry.text
                acc
            }
            uniqueTexts.joinToString("\n")
        }
        val retainedTexts = limitMessageTexts(messageTexts, maxLines, maxCharacters)
        val retainedOwners = orderedOwners.takeLast(retainedTexts.size)
        val messages = retainedOwners.zip(retainedTexts).map { (owner, text) ->
            val (ownerIndex, group) = owner
            val evidence = buildSet {
                add(ReplyEvidence.STRUCTURAL_CONVERSATION)
                if (group.any { it.collectionOrder }) add(ReplyEvidence.COLLECTION_ORDER)
                else if (hasSiblingStructure) add(ReplyEvidence.SIBLING_ORDER)
                else add(ReplyEvidence.MESSAGE_CONTAINER)
                add(ReplyEvidence.SENDER_UNKNOWN)
                add(ReplyEvidence.QUOTE_UNKNOWN)
            }
            // Use the union of the text leaves for the magnetic hit area. The structural owner is
            // often a full-width list row (collection item), which would make almost the whole
            // screen a valid target and prevent cancel-on-empty-space; fall back to the owner only
            // when no leaf has usable bounds.
            val groupRects = group.mapNotNull { entry -> nodes[entry.node.index]?.bounds }
                .filter { it.right > it.left && it.bottom > it.top }
            val ownerRect = nodes[ownerIndex]?.bounds?.takeIf { it.right > it.left && it.bottom > it.top }
            val rects = groupRects.ifEmpty { listOfNotNull(ownerRect) }
            val groupBounds = rects.takeIf { it.isNotEmpty() }?.let { list ->
                IntRect(
                    list.minOf { it.left }, list.minOf { it.top },
                    list.maxOf { it.right }, list.maxOf { it.bottom },
                )
            }
            ReplyMessage(
                text = text,
                nodeIndex = ownerIndex,
                evidence = evidence,
                bounds = groupBounds,
            )
        }
        val contextEvidence = buildSet {
            add(ReplyEvidence.STRUCTURAL_CONVERSATION)
            if (hasCollectionOrder) add(ReplyEvidence.COLLECTION_ORDER)
            else if (hasSiblingStructure) add(ReplyEvidence.SIBLING_ORDER)
            else add(ReplyEvidence.MESSAGE_CONTAINER)
            add(ReplyEvidence.SENDER_UNKNOWN)
            add(ReplyEvidence.QUOTE_UNKNOWN)
        }
        return ReplyContext(
            text = messages.joinToString("\n") { it.text },
            messages = messages,
            evidence = contextEvidence,
        )
    }

    private fun limitMessageTexts(messageTexts: List<String>, maxLines: Int, maxCharacters: Int): List<String> {
        if (maxLines <= 0 || maxCharacters <= 0) return emptyList()
        val retainedNewestFirst = mutableListOf<String>()
        var remainingLines = maxLines
        var remainingCharacters = maxCharacters
        for (text in messageTexts.asReversed()) {
            val separatorCharacters = if (retainedNewestFirst.isEmpty()) 0 else 1
            val availableCharacters = remainingCharacters - separatorCharacters
            if (availableCharacters <= 0 || remainingLines <= 0) break
            var maxLengthForLines = text.length
            var newlineCount = 0
            for (index in text.indices) {
                if (text[index] == '\n' && ++newlineCount >= remainingLines) {
                    maxLengthForLines = index
                    break
                }
            }
            var length = minOf(text.length, maxLengthForLines, availableCharacters)
            if (length > 0 && length < text.length && text[length - 1].isHighSurrogate() && text[length].isLowSurrogate()) length--
            if (length == 0) break
            val limitedText = text.substring(0, length)
            retainedNewestFirst += limitedText
            remainingCharacters -= separatorCharacters + limitedText.length
            remainingLines -= limitedText.count { it == '\n' } + 1
            if (limitedText.length < text.length) break
        }
        return retainedNewestFirst.asReversed()
    }

    /** Explicit, conservative evidence summary for the model request. Never invents identity/quotes. */
    fun evidenceSummary(context: ReplyContext?): String? {
        if (context == null) return null
        val ordering = when {
            ReplyEvidence.COLLECTION_ORDER in context.evidence -> "collection order from accessibility metadata"
            ReplyEvidence.SIBLING_ORDER in context.evidence -> "structural sibling order in the current window"
            ReplyEvidence.MESSAGE_CONTAINER in context.evidence -> "text inside a message container; speaker and chronology unknown"
            else -> "unspecified"
        }
        return buildString {
            appendLine("Conversation evidence:")
            appendLine("- Ordering: $ordering")
            appendLine("- Speaker identity: unknown; do not assume who said each message.")
            appendLine("- Quote relationship: unknown; do not claim that any message quotes another.")
            appendLine("- Scene type: unspecified; do not assume private chat, group chat, or comments.")
            appendLine("- Context quality: generic structurally grouped text only.")
        }.trimEnd()
    }
}
