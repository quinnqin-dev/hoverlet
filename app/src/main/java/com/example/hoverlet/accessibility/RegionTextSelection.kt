package com.example.hoverlet.accessibility

/** Integer rectangle independent of Android geometry classes. */
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun hasPositiveArea(): Boolean = right > left && bottom > top

    fun intersectsPositiveArea(other: IntRect): Boolean =
        hasPositiveArea() && other.hasPositiveArea() &&
            left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

data class RegionTextCandidate(
    val text: String,
    val bounds: IntRect,
    val visible: Boolean,
    val editable: Boolean,
    val blocked: Boolean,
    val traversalOrder: Int,
)

data class RegionTextSelectionResult(
    val texts: List<String>,
    val partialIntersectionCount: Int,
)

/** Selects whole candidate texts whose visible node bounds overlap the requested region. */
object RegionTextSelection {
    fun select(region: IntRect, candidates: Iterable<RegionTextCandidate>): RegionTextSelectionResult {
        if (!region.hasPositiveArea()) return RegionTextSelectionResult(emptyList(), 0)

        val ordered = candidates.asSequence()
            .filter { it.visible && !it.editable && !it.blocked && it.text.isNotBlank() }
            .filter { it.bounds.intersectsPositiveArea(region) }
            .sortedWith(compareBy<RegionTextCandidate> { it.bounds.top }
                .thenBy { it.bounds.left }
                .thenBy { it.traversalOrder })
            .toList()

        val kept = mutableListOf<RegionTextCandidate>()
        for (candidate in ordered) {
            val duplicateIndex = kept.indexOfFirst { previous ->
                previous.text == candidate.text && previous.bounds.intersectsPositiveArea(candidate.bounds)
            }
            if (duplicateIndex < 0) kept += candidate
            else if (isPartial(kept[duplicateIndex], region) && !isPartial(candidate, region)) kept[duplicateIndex] = candidate
        }

        val partialCount = kept.count { candidate -> isPartial(candidate, region) }
        return RegionTextSelectionResult(kept.map { it.text }, partialCount)
    }

    fun limit(result: RegionTextSelectionResult, maxLines: Int = 80, maxCharacters: Int = 6000): RegionTextSelectionResult {
        if (maxLines <= 0 || maxCharacters <= 0) return result.copy(texts = emptyList())
        val retained = mutableListOf<String>()
        var lines = 0
        var characters = 0
        for (text in result.texts) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) continue
            if (lines >= maxLines) break
            val separatorCharacters = if (retained.isEmpty()) 0 else 1
            val remainingCharacters = maxCharacters - characters - separatorCharacters
            if (remainingCharacters <= 0) break
            val lineEnd = indexAfterLines(trimmed, maxLines - lines)
            var takeUntil = minOf(trimmed.length, lineEnd, remainingCharacters)
            if (takeUntil > 0 && takeUntil < trimmed.length && trimmed[takeUntil - 1].isHighSurrogate() && trimmed[takeUntil].isLowSurrogate()) {
                takeUntil--
            }
            if (takeUntil <= 0) break
            val piece = trimmed.substring(0, takeUntil)
            retained += piece
            characters += separatorCharacters + piece.length
            lines += piece.count { it == '\n' } + 1
            if (takeUntil < trimmed.length) break
        }
        return result.copy(texts = retained)
    }

    private fun indexAfterLines(text: String, maxLines: Int): Int {
        var lines = 1
        if (lines >= maxLines) return text.indexOf('\n').takeIf { it >= 0 } ?: text.length
        for (index in text.indices) {
            if (text[index] == '\n' && ++lines > maxLines) return index
        }
        return text.length
    }

    private fun isPartial(candidate: RegionTextCandidate, region: IntRect): Boolean =
        candidate.bounds.left < region.left || candidate.bounds.top < region.top ||
            candidate.bounds.right > region.right || candidate.bounds.bottom > region.bottom
}
