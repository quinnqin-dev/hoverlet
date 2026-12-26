package com.example.hoverlet.accessibility

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context

private const val MAX_CLIPBOARD_CHARACTERS = 6000

/** Returns whether a non-empty clipboard clip exists without reading its item text. */
fun hasClipboardContent(context: Context): Boolean = runCatching {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = clipboard?.primaryClip ?: return@runCatching false
    clip.itemCount > 0 && (
        clip.description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ||
            clip.description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) == true
        )
}.getOrDefault(false)

/** Reads the first clipboard item as text after the caller has obtained consent. */
fun readClipboardOnce(context: Context): String? = runCatching {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = clipboard?.primaryClip ?: return@runCatching null
    if (clip.itemCount == 0) return@runCatching null
    val item = clip.getItemAt(0)
    // coerceToText handles text, styled text, and URI-backed text. A clip with no textual
    // representation is rejected explicitly instead of turning arbitrary data into a string.
    val text = when {
        item.text != null -> item.text.toString()
        item.htmlText != null -> item.htmlText.toString()
        item.uri != null && clip.description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ->
            item.coerceToText(context)?.toString()
        else -> null
    }
    text?.trim()?.take(MAX_CLIPBOARD_CHARACTERS)?.takeIf { it.isNotEmpty() }
}.getOrNull()
