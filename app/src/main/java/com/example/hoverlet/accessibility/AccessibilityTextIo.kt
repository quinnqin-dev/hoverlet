package com.example.hoverlet.accessibility

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Collections
import java.util.IdentityHashMap

class AccessibilityTextIo(
    private val service: HoverletAccessibilityService,
    private val capture: AccessibilityCapture = service.capture(),
) {
    data class SourceText(
        val text: String,
        val scene: Scene,
        val input: AccessibilityCapture.InputCandidate?,
        val isReading: Boolean,
        val explicitSelection: Boolean = false,
        val tree: AccessibilityCapture.StructuredTree? = null,
        val replyContext: ReplyContext? = null,
        val captureReason: CaptureFailureReason? = null,
        val windowSignature: String? = null,
        val targetWindow: TargetWindowIdentity? = null,
        val scanStats: ScanStats? = null,
    )

    data class RegionSourceText(
        val text: String,
        val partialIntersectionCount: Int,
        val packageName: String,
        val targetWindow: TargetWindowIdentity?,
        val captureReason: CaptureFailureReason? = null,
        val scanStats: ScanStats? = null,
    )

    data class WordSourceText(
        val words: List<AccessibilityCapture.WordTextCandidate>,
        val packageName: String,
        val targetWindow: TargetWindowIdentity?,
        val captureReason: CaptureFailureReason? = null,
        val scanStats: ScanStats? = null,
    )

    data class ParagraphSourceText(
        val paragraphs: List<AccessibilityCapture.ParagraphTextCandidate>,
        val packageName: String,
        val targetWindow: TargetWindowIdentity?,
        val captureReason: CaptureFailureReason? = null,
        val scanStats: ScanStats? = null,
    )

    fun captureParagraphCandidates(expectedWindow: TargetWindowIdentity?): ParagraphSourceText {
        val resolved = service.resolveTargetWindow()
            ?: return ParagraphSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_UNRESOLVED)
        if (expectedWindow == null || !expectedWindow.sameWindow(resolved.identity)) {
            runCatching { resolved.root.recycle() }
            return ParagraphSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_CHANGED)
        }
        val candidates = try {
            capture.captureParagraphCandidates(resolved.root, resolved.identity.packageName)
        } finally {
            runCatching { resolved.root.recycle() }
        }
        val stats = capture.lastTraversalStats.let {
            ScanStats(depth = it.maxDepth, nodes = it.nodeCount, textNodes = it.textNodeCount, editableNodes = it.editableNodeCount, elapsedMs = it.elapsedMs, termination = it.termination)
        }
        val stillSameWindow = service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
        return if (stillSameWindow) ParagraphSourceText(candidates, resolved.identity.packageName, resolved.identity, if (candidates.isEmpty()) CaptureFailureReason.NO_CHAT_CONTEXT else null, stats)
        else ParagraphSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_CHANGED, stats)
    }

    fun captureWordCandidates(expectedWindow: TargetWindowIdentity?): WordSourceText {
        if (android.os.Build.VERSION.SDK_INT < 26) return WordSourceText(emptyList(), "", null, CaptureFailureReason.NO_CHAT_CONTEXT)
        val resolved = service.resolveTargetWindow()
            ?: return WordSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_UNRESOLVED)
        if (expectedWindow == null || !expectedWindow.sameWindow(resolved.identity)) {
            runCatching { resolved.root.recycle() }
            return WordSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_CHANGED)
        }
        val candidates = try {
            capture.captureWordCandidates(resolved.root, resolved.identity.packageName)
        } finally {
            runCatching { resolved.root.recycle() }
        }
        val stats = capture.lastTraversalStats.let {
            ScanStats(depth = it.maxDepth, nodes = it.nodeCount, textNodes = it.textNodeCount, editableNodes = it.editableNodeCount, elapsedMs = it.elapsedMs, termination = it.termination)
        }
        val stillSameWindow = service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
        return if (stillSameWindow) WordSourceText(candidates, resolved.identity.packageName, resolved.identity, if (candidates.isEmpty()) CaptureFailureReason.NO_CHAT_CONTEXT else null, stats)
        else WordSourceText(emptyList(), "", null, CaptureFailureReason.WINDOW_CHANGED, stats)
    }

    fun captureRegionText(
        bounds: android.graphics.Rect,
        expectedWindow: TargetWindowIdentity?,
        cancellation: ScanCancellation = ScanCancellation.None,
    ): RegionSourceText {
        val resolved = service.resolveTargetWindow() ?: return RegionSourceText("", 0, "", null, CaptureFailureReason.WINDOW_UNRESOLVED)
        if (expectedWindow == null || !expectedWindow.sameWindow(resolved.identity)) {
            runCatching { resolved.root.recycle() }
            return RegionSourceText("", 0, "", null, CaptureFailureReason.WINDOW_CHANGED)
        }
        val result = try {
            capture.captureRegion(
                bounds,
                requiredPackage = expectedWindow.packageName,
                root = resolved.root,
                cancellation = cancellation,
            )
        } finally {
            runCatching { resolved.root.recycle() }
        }
        val stats = result.stats
        val stillSameWindow = service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
        val failure = when {
            !stillSameWindow -> CaptureFailureReason.WINDOW_CHANGED
            stats.truncated -> CaptureFailureReason.fromTermination(stats.termination)
            else -> null
        }
        return if (stillSameWindow) RegionSourceText(result.text, result.partialIntersectionCount, result.packageName, resolved.identity, failure, stats)
        else RegionSourceText("", 0, "", null, CaptureFailureReason.WINDOW_CHANGED, stats)
    }

    fun targetKey(signature: AccessibilityCapture.NodeSignature, windowSignature: String = activeWindowSignature()): String =
        "${signature.packageName}|${signature.className}|${signature.viewId}|$windowSignature"

    data class WriteTicket(
        val signature: AccessibilityCapture.NodeSignature,
        val packageName: String,
        val originalText: String,
        val generatedText: String,
        /** Text restored by undo; equals [originalText] except when overwriting an earlier generated reply. */
        val undoText: String = originalText,
        val windowSignature: String = "",
        /** In-memory only; never persisted or logged. Used to reject a stale Reply after chat switch. */
        val replyContext: String? = null,
        val targetWindow: TargetWindowIdentity? = null,
        /** Last full conversation context observed for a reply write; not persisted. */
        val fullReplyContext: String? = replyContext,
    )

    sealed class WriteResult {
        data object Success : WriteResult()
        data class Failed(val reason: String) : WriteResult()
    }

    /** Result of an undo attempt. */
    sealed class UndoResult {
        data object Success : UndoResult()
        data class Failed(val reason: String) : UndoResult()
    }

    /** Re-locates and re-validates the input node matching [signature] in the current window. */
    fun locateInput(signature: AccessibilityCapture.NodeSignature): AccessibilityNodeInfo? = locateInputInternal(signature)

    fun captureReadingText(maxLines: Int = 80, maxCharacters: Int = 6000): SourceText {
        val resolved = service.resolveTargetWindow()
            ?: return SourceText("", Scene.READING, null, true, captureReason = CaptureFailureReason.WINDOW_UNRESOLVED)
        val scan = runCatching { capture.scanWithInputs(resolved.root, ScanGoal.REPLY_CONTEXT) }
            .getOrElse {
                val tree = capture.snapshotTree(resolved.root, ScanGoal.REPLY_CONTEXT)
                AccessibilityCapture.ScanWithInputs(tree, emptyList(), tree.stats)
            }
        val input = runCatching { capture.selectInput(scan.candidates) }.getOrNull()
        var returnedInput: AccessibilityNodeInfo? = null
        var sameWindow = false
        val chat = try {
            sameWindow = service.currentTargetWindowIdentity()?.let(resolved.identity::sameWindow) == true
            capture.chatCaptureFromTree(
                tree = scan.tree,
                input = input?.node,
                requiredPackage = resolved.identity.packageName,
                maxLines = maxLines,
                maxCharacters = maxCharacters,
            ).also { if (sameWindow) returnedInput = input?.node }
        } finally {
            recycleOwnedNodes(scan.candidates.map { it.node } + resolved.root, borrowed = returnedInput)
        }
        if (!sameWindow) return SourceText("", Scene.READING, null, true, captureReason = CaptureFailureReason.WINDOW_CHANGED)
        val reason = terminationReason(scan.stats)
        return SourceText(
            chat.text.trim(), Scene.READING, input, isReading = true, tree = chat.tree,
            windowSignature = windowSignature(resolved.identity), targetWindow = resolved.identity,
            captureReason = reason, scanStats = scan.stats,
        )
    }

    /** Captures one target editor and resolves conversation content from the same single traversal. */
    fun captureReplyText(maxLines: Int = 80, maxCharacters: Int = 6000): SourceText {
        val resolvedTarget = service.resolveTargetWindow()
            ?: return SourceText("", Scene.READING, null, true, captureReason = CaptureFailureReason.WINDOW_UNRESOLVED)
        val root = resolvedTarget.root
        var retainedInput: AccessibilityNodeInfo? = null
        val scan = runCatching { capture.scanWithInputs(root, ScanGoal.REPLY_CONTEXT) }
            .getOrElse { AccessibilityCapture.ScanWithInputs(AccessibilityCapture.StructuredTree(emptyList(), null, false), emptyList(), ScanStats()) }
        val candidates = scan.candidates
        try {
            val tree = scan.tree
            val input = runCatching { capture.selectInput(candidates) }.getOrNull()
            val terminationReason = terminationReason(scan.stats)
            val inputReason = if (terminationReason == null) CaptureFailureReason.forInputResolution(candidates.size, input != null) else null
            val targetPackage = resolvedTarget.identity.packageName
            val context = ReplyContextResolver.resolve(
                tree = tree,
                targetPackage = targetPackage.takeIf(String::isNotBlank),
                ownPackages = setOf("com.example.hoverlet"),
                maxLines = maxLines,
                maxCharacters = maxCharacters,
            )
            android.util.Log.d(
                "HoverletCapture",
                "reply rootType=${tree.nodes.firstOrNull()?.className.orEmpty()} rootValid=${tree.nodes.firstOrNull()?.let { it.packageName.isNotBlank() && !CaptureRules.isBlockedPackage(it.packageName) && it.packageName != "com.example.hoverlet" } == true} nodes=${tree.nodes.size} textNodes=${tree.nodes.count { !it.text.isNullOrBlank() }} visibleTextNodes=${tree.nodes.count { it.visible && !it.text.isNullOrBlank() }} candidates=${context.messages.size} resultChars=${context.text.length} stop=${scan.stats.termination.name} ms=${scan.stats.elapsedMs}",
            )
            val captureReason = terminationReason
                ?: inputReason
                ?: if (context.text.isBlank()) CaptureFailureReason.NO_CHAT_CONTEXT else null
            val sameWindow = service.currentTargetWindowIdentity()?.let(resolvedTarget.identity::sameWindow) == true
            if (!sameWindow) {
                return SourceText("", Scene.READING, null, true, captureReason = CaptureFailureReason.WINDOW_CHANGED, scanStats = scan.stats)
            }
            retainedInput = input?.node
            return SourceText(
                text = context.text,
                scene = Scene.READING,
                input = input,
                isReading = true,
                explicitSelection = false,
                tree = tree,
                replyContext = context,
                captureReason = captureReason,
                windowSignature = windowSignature(resolvedTarget.identity),
                targetWindow = resolvedTarget.identity,
                scanStats = scan.stats,
            )
        } finally {
            recycleOwnedNodes(candidates.map { it.node } + root, borrowed = retainedInput)
        }
    }

    data class DirectedReplySource(
        val source: SourceText,
        val messages: List<ReplyMessageCandidate>,
        val targetWindow: TargetWindowIdentity?,
        val scanStats: ScanStats,
    )

    /**
     * Captures coordinate-bearing message candidates and the target editor in one scan for the
     * directed reply gesture. Callers must not rescan on pointer moves; the retained input node
     * must be released with [releaseRetainedInput] if the result is discarded before write.
     */
    fun captureDirectedReplyCandidates(maxMessages: Int = 120): DirectedReplySource? {
        val resolvedTarget = service.resolveTargetWindow() ?: return null
        val root = resolvedTarget.root
        var retainedInput: AccessibilityNodeInfo? = null
        val scan = runCatching { capture.scanWithInputs(root, ScanGoal.REPLY_CONTEXT) }
            .getOrElse { AccessibilityCapture.ScanWithInputs(AccessibilityCapture.StructuredTree(emptyList(), null, false), emptyList(), ScanStats()) }
        val candidates = scan.candidates
        try {
            val tree = scan.tree
            val input = runCatching { capture.selectInput(candidates) }.getOrNull()
            val targetPackage = resolvedTarget.identity.packageName.takeIf(String::isNotBlank)
            // One resolution: MessageExtractor reuses the exact same reply context (and its limits)
            // instead of re-resolving the tree, so the captured text and the extracted messages can
            // never disagree on truncation or use different limits.
            val context = ReplyContextResolver.resolve(
                tree = tree,
                targetPackage = targetPackage,
                ownPackages = setOf("com.example.hoverlet"),
            )
            val extracted = MessageExtractor.extract(
                context = context,
                tree = tree,
                maxMessages = maxMessages,
            )
            val sameWindow = service.currentTargetWindowIdentity()?.let(resolvedTarget.identity::sameWindow) == true
            if (!sameWindow) return null
            val terminationReason = terminationReason(scan.stats)
            val inputReason = if (terminationReason == null) CaptureFailureReason.forInputResolution(candidates.size, input != null) else null
            val captureReason = terminationReason ?: inputReason ?: if (context.text.isBlank()) CaptureFailureReason.NO_CHAT_CONTEXT else null
            retainedInput = input?.node
            val source = SourceText(
                text = context.text,
                scene = Scene.READING,
                input = input,
                isReading = true,
                tree = tree,
                replyContext = context,
                captureReason = captureReason,
                windowSignature = windowSignature(resolvedTarget.identity),
                targetWindow = resolvedTarget.identity,
                scanStats = scan.stats,
            )
            return DirectedReplySource(
                source = source,
                messages = MessageExtractor.toCandidates(extracted),
                targetWindow = resolvedTarget.identity,
                scanStats = scan.stats,
            )
        } finally {
            recycleOwnedNodes(candidates.map { it.node } + root, borrowed = retainedInput)
        }
    }

    /** Recycles the retained editor node of a [DirectedReplySource] that was never used for a write. */
    fun releaseRetainedInput(candidate: AccessibilityCapture.InputCandidate?) {
        candidate?.node?.let { node -> runCatching { node.recycle() } }
    }

    fun captureInputText(): SourceText = captureInputText(raw = false)

    /** Captures editor contents without trimming, for exact write and undo comparisons. */
    fun captureRawInputText(): SourceText = captureInputText(raw = true)

    private fun captureInputText(raw: Boolean): SourceText {
        val resolved = service.resolveTargetWindow()
            ?: return SourceText("", Scene.INPUT, null, isReading = false, captureReason = CaptureFailureReason.WINDOW_UNRESOLVED)
        val scan = runCatching { capture.scanWithInputs(resolved.root, ScanGoal.EDITOR) }
            .getOrElse {
                val tree = capture.snapshotTree(resolved.root, ScanGoal.EDITOR)
                AccessibilityCapture.ScanWithInputs(tree, emptyList(), tree.stats)
            }
        val candidates = scan.candidates
        val input = runCatching { capture.selectInput(candidates) }.getOrNull()
        val sameWindow = service.currentTargetWindowIdentity()?.let(resolved.identity::sameWindow) == true
        val terminationReason = terminationReason(scan.stats)
        var returnedInput: AccessibilityNodeInfo? = null
        try {
            val output = if (input == null || !sameWindow) {
                SourceText(
                    "", Scene.INPUT, null, isReading = false,
                    captureReason = if (!sameWindow) CaptureFailureReason.WINDOW_CHANGED else terminationReason ?: CaptureFailureReason.forInputResolution(candidates.size, resolved = false),
                    scanStats = scan.stats,
                )
            } else {
                val text = if (runCatching { input.node.isShowingHintText }.getOrDefault(false)) ""
                else if (raw) input.text else input.text.trim()
                SourceText(
                    text, Scene.INPUT, input, isReading = false,
                    windowSignature = windowSignature(resolved.identity),
                    targetWindow = resolved.identity,
                    scanStats = scan.stats,
                )
            }
            returnedInput = input?.node.takeIf { input != null && sameWindow }
            return output
        } finally {
            recycleOwnedNodes(candidates.map { it.node } + resolved.root, borrowed = returnedInput)
        }
    }

    fun captureSceneText(maxLines: Int = 80, maxCharacters: Int = 6000): SourceText {
        // A non-empty selection always wins: translating/rephrasing the whole draft while the user
        // only selected a few words is the classic mis-scoped action.
        val resolved = service.resolveTargetWindow()
            ?: return SourceText("", Scene.READING, null, isReading = true, captureReason = CaptureFailureReason.WINDOW_UNRESOLVED)
        val root = resolved.root
        val live = runCatching { capture.scanWithInputs(root, ScanGoal.EDITOR) }
            .getOrElse {
                val tree = capture.snapshotTree(root, ScanGoal.EDITOR)
                AccessibilityCapture.ScanWithInputs(tree, emptyList(), tree.stats)
            }
        val candidates = live.candidates
        val input = runCatching { capture.selectInput(candidates) }.getOrNull()
        var returnedInput: AccessibilityNodeInfo? = null
        try {
            // Check the selected text on the already-resolved focused editor first; only do an
            // additional focused-editor pass when the goal-based early stop may have omitted it.
            val selectedFromInput = input?.node?.let(::selectedText)
            val selectedFromFocus = if (selectedFromInput.isNullOrEmpty()) selectedFromFocusedEditors(root) else null
            val selected = selectedFromInput?.takeIf { it.isNotEmpty() } ?: selectedFromFocus?.takeIf { it.isNotEmpty() }
            val inputText = input?.let {
                if (runCatching { it.node.isShowingHintText }.getOrDefault(false)) ""
                else runCatching { it.text.trim() }.getOrDefault("")
            }.orEmpty()
            val page = if (!selected.isNullOrEmpty() || inputText.isNotEmpty()) "" else runCatching {
                capture.chatCaptureFromTree(
                    tree = live.tree,
                    input = input?.node,
                    requiredPackage = resolved.identity.packageName,
                    maxLines = maxLines,
                    maxCharacters = maxCharacters,
                )
            }.getOrNull()?.text?.trim().orEmpty()
            val sameWindow = service.currentTargetWindowIdentity()?.let(resolved.identity::sameWindow) == true
            returnedInput = input?.node.takeIf { sameWindow }
            if (!sameWindow) return SourceText("", Scene.READING, null, true, captureReason = CaptureFailureReason.WINDOW_CHANGED, scanStats = live.stats)
            val reason = terminationReason(live.stats)
            return when {
                !selected.isNullOrEmpty() -> SourceText(
                    selected, Scene.READING, input, isReading = true, explicitSelection = true,
                    targetWindow = resolved.identity, windowSignature = windowSignature(resolved.identity), scanStats = live.stats,
                )
                input != null && inputText.isNotEmpty() -> SourceText(
                    inputText, Scene.INPUT, input, isReading = false,
                    targetWindow = resolved.identity, windowSignature = windowSignature(resolved.identity), scanStats = live.stats,
                )
                else -> SourceText(
                    page, Scene.READING, input = input, isReading = true,
                    targetWindow = resolved.identity, windowSignature = windowSignature(resolved.identity),
                    captureReason = reason, scanStats = live.stats,
                )
            }
        } finally {
            recycleOwnedNodes(candidates.map { it.node } + root, borrowed = returnedInput)
        }
    }

    /** Resolves the focused selected-text value from a single live scan; null when no editor selection exists. */
    private fun selectedFromFocusedEditors(root: AccessibilityNodeInfo): String? {
        val live = runCatching { capture.scanLiveNodes(root, ScanGoal.EDITOR) }.getOrNull() ?: return null
        try {
            for (node in live.nodes) {
                val value = selectedText(node)
                if (!value.isNullOrEmpty()) return value
            }
            return null
        } finally {
            recycleOwnedNodes(live.nodes, borrowed = root)
        }
    }

    fun prepareWrite(
        input: AccessibilityCapture.InputCandidate,
        generatedText: String,
        expectedCurrentText: String = input.text,
        undoText: String = expectedCurrentText,
        replyContext: String? = null,
        expectedWindowSignature: String? = null,
        expectedTargetWindow: TargetWindowIdentity? = service.currentTargetWindowIdentity(),
        fullReplyContext: String? = replyContext,
    ): WriteTicket = WriteTicket(
        signature = input.signature,
        packageName = input.signature.packageName,
        originalText = expectedCurrentText,
        generatedText = generatedText,
        undoText = undoText,
        windowSignature = expectedWindowSignature ?: expectedTargetWindow?.let(::windowSignature).orEmpty(),
        replyContext = replyContext,
        targetWindow = expectedTargetWindow,
        fullReplyContext = fullReplyContext,
    )

    fun isCurrentWindow(expectedSignature: String): Boolean =
        expectedSignature.isNotBlank() && expectedSignature == activeWindowSignature()

    fun hasUniqueUsableInput(
        candidate: AccessibilityCapture.InputCandidate?,
        expectedText: String? = candidate?.text,
    ): Boolean {
        candidate ?: return false
        val root = service.activeRoot() ?: return false
        val live = runCatching { capture.scanLiveNodes(root, ScanGoal.EDITOR) }.getOrNull()
        if (live == null) {
            runCatching { root.recycle() }
            return false
        }
        val nodes = live.nodes
        try {
            val matches = nodes.filter {
                runCatching { capture.isUsableEditor(it) && signatureOf(it) == candidate.signature }.getOrDefault(false)
            }
            if (live.stats.truncated || matches.size != 1) return false
            val node = matches.single()
            return runCatching {
                node.refresh() && capture.isUsableEditor(node) && signatureOf(node) == candidate.signature &&
                    (if (node.isShowingHintText) "" else node.text?.toString().orEmpty()) == expectedText
            }.getOrDefault(false)
        } finally {
            recycleOwnedNodes(nodes, borrowed = root)
            runCatching { root.recycle() }
        }
    }

    private fun activeWindowSignature(): String = service.currentTargetWindowIdentity()?.let(::windowSignature) ?: "unavailable"

    private fun windowSignature(identity: TargetWindowIdentity): String =
        "${identity.packageName}|${identity.windowType}|${identity.windowId}"

    fun writeToInput(ticket: WriteTicket, cancelled: Boolean = false): WriteResult {
        val snapshot = SafeWriteGuard.Snapshot(
            node = ticket.signature,
            packageName = ticket.packageName,
            originalText = ticket.originalText,
            replyContext = ticket.replyContext,
        )
        fun currentReplyContext(): String? {
            if (ticket.fullReplyContext == null) return null
            val expected = ticket.targetWindow ?: return null
            val resolved = service.resolveTargetWindow() ?: return null
            if (!expected.sameWindow(resolved.identity)) {
                runCatching { resolved.root.recycle() }
                return null
            }
            val scan = try {
                capture.scanWithInputs(resolved.root, ScanGoal.REPLY_CONTEXT)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { resolved.root.recycle() }
            } ?: return null
            recycleOwnedNodes(scan.candidates.map { it.node })
            if (scan.stats.truncated) return null
            val context = runCatching {
                ReplyContextResolver.resolve(scan.tree, targetPackage = ticket.packageName, ownPackages = setOf("com.example.hoverlet"))
            }.getOrNull() ?: return null
            return context.text.takeIf { it.isNotBlank() }
        }
        fun validatedNode(): AccessibilityNodeInfo? {
            val expectedWindow = ticket.targetWindow ?: return null
            val resolvedTarget = service.resolveTargetWindow() ?: return null
            val root = resolvedTarget.root
            if (!expectedWindow.sameWindow(resolvedTarget.identity) || ticket.windowSignature != windowSignature(resolvedTarget.identity)) {
                runCatching { root.recycle() }
                return null
            }
            val live = runCatching { capture.scanLiveNodes(root, ScanGoal.DIAGNOSTICS) }.getOrNull()
            if (live == null) {
                runCatching { root.recycle() }
                return null
            }
            val matches = live.nodes
            val truncated = live.stats.truncated
            val matching = matches.filter {
                runCatching { capture.isUsableEditor(it) && signatureOf(it) == ticket.signature }.getOrDefault(false)
            }
            if (truncated || matching.size != 1) {
                recycleOwnedNodes(matches)
                runCatching { root.recycle() }
                return null
            }
            val candidate = matching.single()
            val accepted = try {
                if (!runCatching { candidate.refresh() }.getOrDefault(false)) false
                else if (!runCatching { capture.isUsableEditor(candidate) }.getOrDefault(false)) false
                else {
                    // An empty editor can report a null text after refresh(); it is still the same
                    // empty field we captured (capture reads null as ""), so normalize before compare.
                    val currentText = if (runCatching { candidate.isShowingHintText }.getOrDefault(false)) ""
                    else runCatching { candidate.text?.toString().orEmpty() }.getOrNull()
                    val currentSignature = runCatching { signatureOf(candidate) }.getOrNull()
                    val currentFullContext = currentReplyContext()
                    val stillSameWindow = service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
                    stillSameWindow && SafeWriteGuard.canFill(
                        snapshot.copy(replyContext = ticket.fullReplyContext), currentSignature, currentText,
                        currentReplyContext = currentFullContext, cancelled = cancelled,
                    )
                }
            } catch (_: Exception) {
                false
            }
            recycleOwnedNodes(matches, borrowed = candidate.takeIf { accepted })
            runCatching { root.recycle() }
            return candidate.takeIf { accepted }
        }
        val writeNode = validatedNode() ?: return WriteResult.Failed("write_rejected")
        val actionSucceeded = try {
            runCatching {
                writeNode.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            ticket.generatedText,
                        )
                    },
                )
            }.getOrDefault(false)
        } finally {
            runCatching { writeNode.recycle() }
        }
        if (!actionSucceeded) return WriteResult.Failed("write_failed")
        val confirmedNode = locateInputInternal(ticket.signature, ticket.targetWindow)
            ?: return WriteResult.Failed("refresh_failed")
        try {
            if (!runCatching { confirmedNode.refresh() }.getOrDefault(false)) return WriteResult.Failed("refresh_failed")
            val confirmedSignature = runCatching { signatureOf(confirmedNode) }.getOrNull()
            val confirmedText = if (runCatching { confirmedNode.isShowingHintText }.getOrDefault(false)) ""
            else runCatching { confirmedNode.text?.toString().orEmpty() }.getOrNull()
            return if (confirmedSignature == ticket.signature && confirmedText == ticket.generatedText &&
                ticket.targetWindow?.let { expected -> service.currentTargetWindowIdentity()?.let(expected::sameWindow) } == true
            ) WriteResult.Success else WriteResult.Failed("refresh_failed")
        } finally {
            runCatching { confirmedNode.recycle() }
        }
    }

    fun undo(ticket: WriteTicket): UndoResult {
        val expectedWindow = ticket.targetWindow ?: return UndoResult.Failed("target_changed")
        if (service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) != true) return UndoResult.Failed("target_changed")
        val node = locateInputInternal(ticket.signature, expectedWindow) ?: return UndoResult.Failed("input_unavailable")
        try {
            val currentText = if (runCatching { node.isShowingHintText }.getOrDefault(false)) ""
            else runCatching { node.text?.toString().orEmpty() }.getOrNull()
            val currentSignature = runCatching { signatureOf(node) }.getOrNull()
            val snapshot = SafeWriteGuard.Snapshot(
                node = ticket.signature,
                packageName = ticket.packageName,
                originalText = ticket.originalText,
                replyContext = ticket.replyContext,
            )
            val currentReplyContext = if (ticket.fullReplyContext == null) null else {
                val resolved = service.resolveTargetWindow() ?: return UndoResult.Failed("target_changed")
                if (!expectedWindow.sameWindow(resolved.identity)) {
                    runCatching { resolved.root.recycle() }
                    return UndoResult.Failed("target_changed")
                }
                val scan = try {
                    capture.scanWithInputs(resolved.root, ScanGoal.REPLY_CONTEXT)
                } finally {
                    runCatching { resolved.root.recycle() }
                }
                recycleOwnedNodes(scan.candidates.map { it.node })
                if (scan.stats.truncated) return UndoResult.Failed("target_changed")
                ReplyContextResolver.resolve(scan.tree, targetPackage = ticket.packageName, ownPackages = setOf("com.example.hoverlet"))
                    .text.takeIf(String::isNotBlank)
            }
            if (!SafeWriteGuard.canUndo(snapshot.copy(replyContext = ticket.fullReplyContext), currentSignature, currentText, ticket.generatedText, currentReplyContext)) {
                return UndoResult.Failed("undo_rejected")
            }
            val actionSucceeded = runCatching {
                node.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, ticket.undoText) },
                )
            }.getOrDefault(false)
            if (!actionSucceeded) return UndoResult.Failed("undo_failed")
            val confirmed = locateInputInternal(ticket.signature, expectedWindow) ?: return UndoResult.Failed("refresh_failed")
            try {
                val refreshed = runCatching { confirmed.refresh() }.getOrDefault(false)
                val restoredText = if (refreshed) runCatching {
                    if (confirmed.isShowingHintText) "" else confirmed.text?.toString().orEmpty()
                }.getOrNull() else null
                return if (refreshed && restoredText == ticket.undoText &&
                    service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
                ) UndoResult.Success else UndoResult.Failed("refresh_failed")
            } finally {
                runCatching { confirmed.recycle() }
            }
        } finally {
            runCatching { node.recycle() }
        }
    }

    fun nodeSignature(node: AccessibilityNodeInfo): AccessibilityCapture.NodeSignature = signatureOf(node)

    fun traversalStats(): AccessibilityCapture.TraversalStats = capture.lastTraversalStats

    fun selectedText(node: AccessibilityNodeInfo): String? = runCatching {
        if (!node.isFocused || !node.isEditable) return@runCatching null
        extractSelection(
            node.text?.toString(),
            node.textSelectionStart,
            node.textSelectionEnd,
        )
    }.getOrNull()

    private fun locateInputInternal(
        expected: AccessibilityCapture.NodeSignature,
        expectedWindow: TargetWindowIdentity? = null,
    ): AccessibilityNodeInfo? {
        val resolved = runCatching { service.resolveTargetWindow() }.getOrNull() ?: return null
        if (expectedWindow != null && !expectedWindow.sameWindow(resolved.identity)) {
            runCatching { resolved.root.recycle() }
            return null
        }
        val root = resolved.root
        val live = runCatching { capture.scanLiveNodes(root, ScanGoal.DIAGNOSTICS) }.getOrNull()
        if (live == null) {
            runCatching { root.recycle() }
            return null
        }
        val nodes = live.nodes
        val matches = nodes.filter {
            runCatching { capture.isUsableEditor(it) && signatureOf(it) == expected }.getOrDefault(false)
        }
        val candidate = if (live.stats.truncated || matches.size != 1) null else matches.single()
        recycleOwnedNodes(nodes + root, borrowed = candidate)
        return candidate
    }

    private fun signatureOf(node: AccessibilityNodeInfo): AccessibilityCapture.NodeSignature =
        runCatching {
            AccessibilityCapture.NodeSignature(
                packageName = node.packageName?.toString().orEmpty(),
                className = node.className?.toString().orEmpty(),
                viewId = node.viewIdResourceName.orEmpty(),
                bounds = android.graphics.Rect().also { node.getBoundsInScreen(it) },
            )
        }.getOrThrow()

    private fun recycleOwnedNodes(nodes: List<AccessibilityNodeInfo>, borrowed: AccessibilityNodeInfo? = null) {
        val seen = Collections.newSetFromMap(IdentityHashMap<AccessibilityNodeInfo, Boolean>())
        nodes.forEach { if (it !== borrowed && seen.add(it)) runCatching { it.recycle() } }
    }

    private fun terminationReason(stats: ScanStats): CaptureFailureReason? =
        CaptureFailureReason.fromTermination(stats.termination)
}
