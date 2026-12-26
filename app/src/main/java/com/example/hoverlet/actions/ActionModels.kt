package com.example.hoverlet.actions

/** Stable identifiers for the built-in actions. Order shown in UI is persisted separately. */
enum class ActionId(val serialized: String) {
    POLISH("polish"),
    GENERATE_REPLY("generate_reply"),
    TRANSLATE("translate");

    companion object {
        fun fromSerialized(value: String?): ActionId? = entries.firstOrNull { it.serialized == value }
    }
}

enum class ActionInputSource(val serialized: String) {
    INPUT("input"),
    READING("reading"),
    AUTO("auto");

    companion object {
        fun fromSerialized(value: String?): ActionInputSource = when (value?.trim()?.lowercase()) {
            "input" -> INPUT
            "reading" -> READING
            "auto", "any" -> AUTO
            else -> AUTO
        }
    }
}

/** Custom instruction output destination. */
enum class ActionOutputMode(val serialized: String) {
    REPLACE_INPUT("replace"),
    SHOW_RESULT("result"),
    COPY_TO_CLIPBOARD("clipboard");

    companion object {
        /** Unknown values fall back to the non-destructive result panel. */
        fun fromSerialized(value: String?): ActionOutputMode = when (value?.trim()?.lowercase()) {
            "replace" -> REPLACE_INPUT
            "result" -> SHOW_RESULT
            "clipboard", "copy" -> COPY_TO_CLIPBOARD
            else -> SHOW_RESULT
        }
    }
}

/** Reading content can never be configured to overwrite an editor. */
fun CustomAction.safeOutputMode(): ActionOutputMode =
    if (inputSource == ActionInputSource.READING && outputMode == ActionOutputMode.REPLACE_INPUT) {
        ActionOutputMode.SHOW_RESULT
    } else outputMode

data class CustomAction(
    val id: String,
    val name: String,
    val icon: String = "✨",
    val prompt: String,
    val inputSource: ActionInputSource = ActionInputSource.AUTO,
    val enabled: Boolean = true,
    /** Kept for decoding older data; text actions now always fill the input. */
    val outputMode: ActionOutputMode = ActionOutputMode.REPLACE_INPUT,
)

enum class PolishLevel(val serialized: String) {
    LIGHT("Light"),
    BALANCED("Balanced"),
    STRONG("Strong");

    companion object {
        fun fromSerialized(value: String?): PolishLevel =
            entries.firstOrNull { it.serialized.equals(value, ignoreCase = true) } ?: BALANCED
    }
}

enum class TranslateMode(val serialized: String) {
    SMART_SWITCH("SmartSwitch"),
    FIXED("Fixed"),
    ASK_EACH_TIME("AskEachTime");

    companion object {
        fun fromSerialized(value: String?): TranslateMode = when {
            value.equals(ASK_EACH_TIME.serialized, ignoreCase = true) -> SMART_SWITCH
            else -> entries.firstOrNull { it.serialized.equals(value, ignoreCase = true) } ?: SMART_SWITCH
        }
    }
}

enum class TranslateSelectionMode(val serialized: String) {
    PARAGRAPH("Paragraph"),
    WORD("Word");

    companion object {
        fun fromSerialized(value: String?): TranslateSelectionMode =
            entries.firstOrNull { it.serialized.equals(value, ignoreCase = true) } ?: PARAGRAPH
    }
}

enum class ReplyStyleCategory(val key: String) { GENERAL("general"), FUN("fun"), MOOD("mood") }

/** The 15 built-in reply styles. [instruction] is passed to the model as style guidance. */
data class ReplyStyle(
    val id: String,
    val emoji: String,
    val name: String,
    val category: ReplyStyleCategory,
    val instruction: String,
)

object ReplyStyleCatalog {
    val styles: List<ReplyStyle> = listOf(
        ReplyStyle("auto", "✨", "Auto", ReplyStyleCategory.GENERAL, "Adapt the tone and wording to the conversation context intelligently."),
        ReplyStyle("natural", "💬", "Natural", ReplyStyleCategory.GENERAL, "Sound like a real person texting: casual, smooth, conversational, no AI stiffness."),
        ReplyStyle("friendly", "😊", "Friendly", ReplyStyleCategory.GENERAL, "Warm, positive, approachable and encouraging without being over the top."),
        ReplyStyle("professional", "💼", "Professional", ReplyStyleCategory.GENERAL, "Formal, polite, clear and business-appropriate."),
        ReplyStyle("concise", "⚡", "Concise", ReplyStyleCategory.GENERAL, "Very short and direct, no filler or redundancy."),
        ReplyStyle("funny", "😂", "Funny", ReplyStyleCategory.FUN, "Humorous, exaggerated and playful; make the other person laugh."),
        ReplyStyle("witty", "😎", "Witty", ReplyStyleCategory.FUN, "Clever, smart and quick; playful wordplay or a sharp observation."),
        ReplyStyle("sarcastic", "😏", "Sarcastic", ReplyStyleCategory.FUN, "Dry irony and light teasing, clearly in jest."),
        ReplyStyle("flirty", "😉", "Flirty", ReplyStyleCategory.FUN, "Playful, teasing and charming in a tasteful, respectful way."),
        ReplyStyle("savage", "😈", "Savage", ReplyStyleCategory.FUN, "Bold, sharp and merciless roast-style comeback, still safe and non-abusive."),
        ReplyStyle("cold", "🧊", "Cold", ReplyStyleCategory.MOOD, "Aloof, distant and minimal, showing little interest."),
        ReplyStyle("angry", "😠", "Angry", ReplyStyleCategory.MOOD, "Clearly expresses anger and displeasure, firm but not abusive."),
        ReplyStyle("annoyed", "🙄", "Annoyed", ReplyStyleCategory.MOOD, "Impatient and mildly complaining, with a hint of exasperation."),
        ReplyStyle("sweet", "🥺", "Sweet", ReplyStyleCategory.MOOD, "Gentle, affectionate, caring and warm."),
        ReplyStyle("assertive", "🦁", "Assertive", ReplyStyleCategory.MOOD, "Confident, firm and clear about boundaries without being rude."),
    )

    fun byId(id: String?): ReplyStyle = styles.firstOrNull { it.id == id } ?: styles.first()
    fun inCategory(category: ReplyStyleCategory): List<ReplyStyle> = styles.filter { it.category == category }
}

/**
 * Orders the reply styles shown at the top of the style picker: favorites first, then recently used,
 * then the remaining styles in catalog order. Unknown ids are ignored and duplicates removed.
 */
fun orderedReplyStyles(
    favorites: List<String>,
    recent: List<String>,
    all: List<ReplyStyle> = ReplyStyleCatalog.styles,
): List<ReplyStyle> {
    val byId = all.associateBy { it.id }
    val seen = linkedSetOf<String>()
    val result = ArrayList<ReplyStyle>(all.size)
    (favorites + recent).forEach { id ->
        if (seen.add(id)) byId[id]?.let(result::add)
    }
    all.forEach { style -> if (seen.add(style.id)) result += style }
    return result
}

/** User-adjustable parameters for built-in actions. */
data class ActionParameters(
    val polishLevel: PolishLevel = PolishLevel.BALANCED,
    val translateMode: TranslateMode = TranslateMode.SMART_SWITCH,
    val translateLangA: String = "SYSTEM",
    val translateLangB: String = "en",
    val translateFixedTarget: String = "en",
    /** Most recently chosen concrete AI targets, newest first, capped at three. */
    val recentTranslateTargets: List<String> = emptyList(),
    val replyLength: String = "Auto",
    val replyPersonalStyle: String = "",
    val replyDefaultStyleId: String = "auto",
    val translateSelectionMode: TranslateSelectionMode = TranslateSelectionMode.PARAGRAPH,
)
