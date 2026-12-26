package com.example.hoverlet.accessibility

/** Identity evidence is intentionally conservative; layout direction alone is never sufficient. */
enum class SenderIdentity { SELF, OTHER, UNKNOWN }

data class ReplyMessageCandidate(
    val id: Int,
    val text: String,
    val bounds: IntRect?,
    val sender: SenderIdentity = SenderIdentity.UNKNOWN,
    val senderLabel: String? = null,
    /**
     * Optional stable participant key (contact/account id) that distinguishes multiple non-self
     * participants. SenderIdentity collapses every other participant to OTHER, so a multi-party
     * chat otherwise looks indistinguishable from a private 1:1 conversation.
     */
    val participantId: String? = null,
)

data class DirectedReplyContext(
    val targetId: Int,
    val targetText: String,
    val targetSender: SenderIdentity,
    val before: List<ReplyMessageCandidate>,
    val after: List<ReplyMessageCandidate>,
    val sameSenderOnly: Boolean,
    val hasAuxiliaryContext: Boolean,
) {
    /** Context messages in chronological order, excluding the target itself. */
    val auxiliary: List<ReplyMessageCandidate> get() = before + after
}

object SenderIdentityResolver {
    private val selfMarkers = setOf("you", "me", "myself", "self", "sent", "outgoing")
    private val otherMarkers = setOf("other", "incoming", "received", "peer", "them")
    /** View ids that identify the outgoing/incoming editor rather than message bodies. */
    private val selfViewIds = Regex("(?:^|[^a-z0-9_])(?:me|my|outgoing|sent|self)(?:$|[^a-z0-9_])", RegexOption.IGNORE_CASE)
    private val otherViewIds = Regex("(?:^|[^a-z0-9_])(?:incoming|received|other|peer|them)(?:$|[^a-z0-9_])", RegexOption.IGNORE_CASE)
    private val selfCjk = setOf("我", "本人", "自分")
    private val otherCjk = setOf("对方")
    private const val MAX_ROLE_LABEL_LENGTH = 24
    private val sentencePunctuation = charArrayOf('.', ',', '!', '?', ';', '。', '，', '！', '？', '；', '\n', '\r')

    /**
     * Only explicit accessibility descriptions/view ids count. Chat body wording such as
     * "Do you know?" is ordinary conversation text and must never be mistaken for sender evidence;
     * position (left/right) is never consulted.
     */
    fun fromEvidence(label: String?, description: String?, viewId: String?): SenderIdentity {
        // The description/label is explicit evidence only when it is a short interface role label,
        // not a sentence or message body.
        fun classify(value: String?): SenderIdentity {
            val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return SenderIdentity.UNKNOWN
            val text = raw.trimEnd(':', ' ', '\t', '：').trim()
            if (text.isEmpty() || text.length > MAX_ROLE_LABEL_LENGTH) return SenderIdentity.UNKNOWN
            if (text.any { it in sentencePunctuation }) return SenderIdentity.UNKNOWN
            val normalized = text.lowercase()
            if (normalized in selfMarkers || text in selfCjk) return SenderIdentity.SELF
            if (normalized in otherMarkers || text in otherCjk) return SenderIdentity.OTHER
            return SenderIdentity.UNKNOWN
        }
        val labelIdentity = classify(label)
        if (labelIdentity != SenderIdentity.UNKNOWN) return labelIdentity
        val descriptionIdentity = classify(description)
        if (descriptionIdentity != SenderIdentity.UNKNOWN) return descriptionIdentity
        if (selfViewIds.containsMatchIn(viewId.orEmpty())) return SenderIdentity.SELF
        if (otherViewIds.containsMatchIn(viewId.orEmpty())) return SenderIdentity.OTHER
        return SenderIdentity.UNKNOWN
    }
}

/**
 * Builds the directed reply context: the selected message is the only reply target and the
 * surrounding messages are auxiliary context. Never invents messages, never scrolls, and falls
 * back to target-only context when no surrounding messages are available.
 */
object ContextBuilder {
    const val DEFAULT_BEFORE = 10
    const val DEFAULT_AFTER = 3

    fun build(
        messages: List<ReplyMessageCandidate>,
        targetId: Int,
        beforeLimit: Int = DEFAULT_BEFORE,
        afterLimit: Int = DEFAULT_AFTER,
    ): DirectedReplyContext? {
        val targetIndex = messages.indexOfFirst { it.id == targetId }
        if (targetIndex < 0) return null
        val target = messages[targetIndex]
        // SenderIdentity collapses every non-self participant to OTHER, so a plain SELF/OTHER
        // conversation is a private 1:1 chat and must never drop the other participant's messages.
        // Sender prioritization only applies when the window really carries multiple distinct
        // participants: either an explicit participant key beyond self/other, or more than two
        // distinct non-unknown identities (which also covers legacy UNKNOWN-as-participant data).
        val distinctParticipants = messages
            .map { message -> message.participantId ?: message.sender.participantKey() }
            .filter { it != SenderIdentity.UNKNOWN.participantKey() }
            .distinct()
            .size
        val groupContext = target.sender != SenderIdentity.UNKNOWN && distinctParticipants > 2
        // Group prioritization runs over the full before/after lists so a same-sender message outside
        // the nearest-N window can still claim a slot; non-group chats keep the nearest-N window
        // semantics and never drop anything.
        val before = if (groupContext) prioritize(messages.subList(0, targetIndex), target.sender, fromStart = false, limit = beforeLimit)
        else messages.subList(0, targetIndex).takeLast(beforeLimit.coerceAtLeast(0))
        val after = if (groupContext) prioritize(messages.subList(targetIndex + 1, messages.size), target.sender, fromStart = true, limit = afterLimit)
        else messages.subList(targetIndex + 1, messages.size).take(afterLimit.coerceAtLeast(0))
        return DirectedReplyContext(
            targetId = target.id,
            targetText = target.text,
            targetSender = target.sender,
            before = before,
            after = after,
            sameSenderOnly = groupContext,
            hasAuxiliaryContext = before.isNotEmpty() || after.isNotEmpty(),
        )
    }

    private fun otherOf(identity: SenderIdentity): SenderIdentity = when (identity) {
        SenderIdentity.SELF -> SenderIdentity.OTHER
        SenderIdentity.OTHER -> SenderIdentity.SELF
        SenderIdentity.UNKNOWN -> SenderIdentity.UNKNOWN
    }

    /**
     * Canonical participant key. Explicit [participantId] wins; otherwise the coarse identity is
     * used, with UNKNOWN kept distinct so an unresolved sender never silently merges with a known
     * participant.
     */
    private fun SenderIdentity.participantKey(): String = when (this) {
        SenderIdentity.SELF -> "self"
        SenderIdentity.OTHER -> "other"
        SenderIdentity.UNKNOWN -> "unknown"
    }

    /**
     * In multi-participant chats, messages get capacity primarily by how close they are to the
     * target; equally close messages (if any) prefer the target sender. Remaining capacity is
     * filled outward from the target, and the chosen window is returned in chronological order.
     *
     * `fromStart` is false for the window before the target (closest to the target are the last
     * entries) and true for the window after the target (closest are the first entries). When the
     * window is larger than [limit], exactly [limit] entries are returned; when smaller, every
     * entry is kept. Nothing is dropped in non-group chats.
     */
    private fun prioritize(
        window: List<ReplyMessageCandidate>,
        targetSender: SenderIdentity,
        fromStart: Boolean,
        limit: Int
    ): List<ReplyMessageCandidate> {
        if (window.isEmpty() || limit <= 0) return emptyList()
        val selectedIndices = window.indices
            .sortedWith(
                compareBy<Int> { index -> if (fromStart) index else window.lastIndex - index }
                    .thenBy { index ->
                        when (window[index].sender) {
                            targetSender -> 0
                            SenderIdentity.UNKNOWN -> 2
                            else -> 1
                        }
                    }
                    .thenBy { index -> index }
            )
            .take(limit)
            .sorted()
        return selectedIndices.map { window[it] }
    }
}
