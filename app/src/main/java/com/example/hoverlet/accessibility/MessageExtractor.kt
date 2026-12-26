package com.example.hoverlet.accessibility

/** Extracts coordinate-bearing message candidates from one already captured tree. */
object MessageExtractor {
    data class ExtractedMessage(
        val id: Int,
        val text: String,
        val bounds: IntRect?,
        val sender: SenderIdentity,
        val nodeIndex: Int,
    )

    fun extract(
        tree: AccessibilityCapture.StructuredTree,
        targetPackage: String? = null,
        ownPackages: Set<String> = setOf("com.example.hoverlet"),
        blockedPackages: Set<String> = emptySet(),
        maxMessages: Int = 120,
        maxLines: Int = 80,
        maxCharacters: Int = 6000,
    ): List<ExtractedMessage> {
        if (maxMessages <= 0) return emptyList()
        val context = ReplyContextResolver.resolve(
            tree = tree,
            targetPackage = targetPackage,
            blockedPackages = blockedPackages,
            ownPackages = ownPackages,
            maxLines = maxLines,
            maxCharacters = maxCharacters,
        )
        return extract(context, tree, maxMessages)
    }

    /**
     * Extracts candidates from an already resolved [ReplyContext] so the messages and the text used
     * for the reply context cannot come from two different resolutions (or limits). Keeps the newest
     * [maxMessages] entries; message ids remain their positions in the full context.
     */
    fun extract(
        context: ReplyContext,
        tree: AccessibilityCapture.StructuredTree,
        maxMessages: Int = 120,
    ): List<ExtractedMessage> {
        if (maxMessages <= 0) return emptyList()
        val nodesByIndex = tree.nodes.associateBy { it.index }
        val retainedIndices: List<Int> = context.messages.indices.toList().takeLast(maxMessages)
        return retainedIndices.mapNotNull { index ->
            val message = context.messages[index]
            val owner = nodesByIndex[message.nodeIndex]
            val duplicateDescriptions = tree.nodes.asSequence()
                .filter { it.index != message.nodeIndex && it.text?.trim() == message.text.trim() && it.contentDescription != null }
                .mapNotNull { it.contentDescription }
                .distinct()
                .toList()
            // A duplicate body (for example a single "OK") can carry a description belonging to a
            // different node. Prefer a same-parent duplicate, and only fall back to a unique
            // description across all duplicates; otherwise the sender is left unknown instead of
            // attaching the wrong node's description.
            val sameParentDescriptions = owner?.let { o ->
                tree.nodes.asSequence()
                    .filter { it.parentIndex == o.parentIndex && it.index != message.nodeIndex && it.text?.trim() == message.text.trim() && it.contentDescription != null }
                    .mapNotNull { it.contentDescription }
                    .distinct()
                    .toList()
            } ?: emptyList()
            val description = when {
                !owner?.contentDescription.isNullOrBlank() -> owner.contentDescription
                sameParentDescriptions.size == 1 -> sameParentDescriptions.single()
                duplicateDescriptions.size == 1 -> duplicateDescriptions.single()
                else -> null
            }
            val sender = SenderIdentityResolver.fromEvidence(
                label = null,
                description = description,
                viewId = owner?.viewId,
            )
            ExtractedMessage(
                id = index,
                text = message.text,
                bounds = message.bounds,
                sender = sender,
                nodeIndex = message.nodeIndex,
            )
        }
    }

    fun toCandidates(messages: List<ExtractedMessage>): List<ReplyMessageCandidate> = messages.map { message ->
        ReplyMessageCandidate(
            id = message.id,
            text = message.text,
            bounds = message.bounds,
            sender = message.sender,
        )
    }
}
