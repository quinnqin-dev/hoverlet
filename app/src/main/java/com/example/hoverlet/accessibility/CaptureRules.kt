package com.example.hoverlet.accessibility

/** Pure capture rules shared by node discovery and unit tests. */
enum class ChatSenderEvidence { SELF, OTHER, UNKNOWN }
enum class ReplySceneEvidence { PRIVATE_CHAT, GROUP_CHAT, COMMENT_THREAD, UNKNOWN }

object CaptureRules {
    private val blockedPackage = Regex(
        "(?:password|authenticator|banking|wallet|payment|systemui|inputmethod|keyboard|gboard|sogou|baidu\\.input|screenshot|screenrecorder|screen_recorder)",
        RegexOption.IGNORE_CASE,
    )
    private val ignoredUiText = Regex(
        "^(?:Gemini(?:\\s*自动)?|问问\\s*Gemini|Ask\\s*Gemini|输入消息|輸入消息|输入讯息|輸入訊息|AI|新建聊天|新建对话|复制回复|朗读|好评|差评|重新生成回复|Send|Hold to Talk|Emoji|More options|Tap to pay|Voice call|Video call|Type a message|Message|New chat|Copy|Share|Regenerate|Good response|Bad response|Reply|回复|发送|按住\\s*说话|表情|更多功能，已折叠|语音通话|视频通话|文件|相册|复制|分享|重新生成|新对话)$",
        RegexOption.IGNORE_CASE,
    )
    private val placeholder = Regex(
        "^(?:输入消息|輸入消息|输入讯息|輸入訊息|消息|Message|Type a message|Write a message)$",
        RegexOption.IGNORE_CASE,
    )
    private val timeOrDate = Regex(
        "^(?:\\d{1,2}:\\d{2}(?:\\s?[AP]M)?|(?:周[一二三四五六日天]|星期[一二三四五六日天]|昨天|今天|\\d{1,2}月\\d{1,2}日)\\s*\\d{1,2}:\\d{2}|LV\\d+)$",
        RegexOption.IGNORE_CASE,
    )

    /** Selects a root only when foreground window evidence identifies exactly one candidate. */
    internal fun selectForegroundWindowIndex(foreground: List<Boolean>): Int? {
        val indices = foreground.indices.filter { foreground[it] }
        return indices.singleOrNull()
    }

    fun isBlockedPackage(packageName: String?, configuredBlocked: Set<String> = emptySet()): Boolean {
        val p = packageName.orEmpty()
        return p.isBlank() || p == "android" || p in configuredBlocked || blockedPackage.containsMatchIn(p)
    }

    fun isEditorPlaceholder(packageName: String?, rawText: String, showingHint: Boolean): Boolean {
        if (showingHint) return true
        val text = rawText.trim()
        if (text.isEmpty()) return false
        val p = packageName.orEmpty()
        val gemini = Regex("^com\\.google\\.android\\.(?:apps\\.bard|googlequicksearchbox)$").matches(p)
        if (gemini && Regex("^(?:问问\\s*Gemini|Ask\\s*Gemini)$", RegexOption.IGNORE_CASE).matches(text)) return true
        val telegram = Regex("^(?:org\\.telegram(?:\\.|$)|org\\.thunderdog\\.challegram(?:\\.|$)|tw\\.nekomimi\\.nekogram(?:\\.|$))").containsMatchIn(p)
        return telegram && placeholder.matches(text)
    }

    private val telegramMessageTime = Regex(
        "\\r?\\n(?:Received|Sent) at (?:[01]?\\d|2[0-3]):[0-5]\\d(?:[ \\u00a0][AP]M)?$",
        RegexOption.IGNORE_CASE,
    )

    fun paragraphText(packageName: String, text: String): String =
        if (packageName == "org.telegram.messenger") text.replace(telegramMessageTime, "").trimEnd() else text

    fun shouldIgnoreChatText(text: String): Boolean {
        val value = text.trim()
        if (value.isEmpty()) return true
        if (ignoredUiText.matches(value) || timeOrDate.matches(value)) return true
        return Regex("^Gemini\\s*是一款\\s*AI\\s*工具[，,].*回答.*正确.*[。.]?$", RegexOption.IGNORE_CASE).matches(value) ||
            Regex("^Gemini can make mistakes.*$", RegexOption.IGNORE_CASE).matches(value)
    }

    fun limitLines(lines: List<String>, maxLines: Int, maxCharacters: Int): List<String> {
        if (maxLines <= 0 || maxCharacters <= 0) return emptyList()
        val selected = lines.map { it.trim() }.filter { it.isNotEmpty() }.takeLast(maxLines)
        val result = ArrayDeque<String>()
        var length = 0
        for (line in selected.asReversed()) {
            val added = line.length + if (result.isEmpty()) 0 else 1
            if (length + added > maxCharacters) break
            result.addFirst(line)
            length += added
        }
        return result.toList()
    }
}
