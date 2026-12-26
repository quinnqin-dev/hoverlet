package com.example.hoverlet.actions

/** Pure helpers for creating a custom action from a built-in Action as a template. */
enum class CustomInstructionTemplate(
    val id: String,
    val inputSource: ActionInputSource,
    val outputMode: ActionOutputMode,
    val icon: String,
) {
    SUMMARY("summary", ActionInputSource.READING, ActionOutputMode.SHOW_RESULT, "reply"),
    EXPLAIN("explain", ActionInputSource.READING, ActionOutputMode.SHOW_RESULT, "reply"),
    CORRECT("correct", ActionInputSource.INPUT, ActionOutputMode.REPLACE_INPUT, "grammar"),
    EXPAND("expand", ActionInputSource.INPUT, ActionOutputMode.REPLACE_INPUT, "polish"),
    KEY_POINTS("key_points", ActionInputSource.READING, ActionOutputMode.SHOW_RESULT, "reply"),
    TITLE("title", ActionInputSource.READING, ActionOutputMode.SHOW_RESULT, "translate"),
    SIMPLIFY("simplify", ActionInputSource.INPUT, ActionOutputMode.REPLACE_INPUT, "polish"),
}

object ActionTemplates {
    fun fromInstructionTemplate(
        template: CustomInstructionTemplate,
        newId: String,
        localizedName: String,
        localizedPrompt: String,
    ): CustomAction = CustomAction(
        id = newId,
        name = localizedName,
        icon = template.icon,
        prompt = localizedPrompt,
        inputSource = template.inputSource,
        enabled = true,
        outputMode = template.outputMode,
    )

    fun promptFor(id: ActionId, params: ActionParameters): String = when (id) {
        ActionId.POLISH -> ActionPrompts.polish(params.polishLevel)
        ActionId.GENERATE_REPLY -> ActionPrompts.generateReply(ReplyStyleCatalog.byId("auto"), params.replyPersonalStyle, params.replyLength)
        ActionId.TRANSLATE -> ActionPrompts.translate(params.translateMode, null, params, "")
    }

    fun inputSourceFor(id: ActionId): ActionInputSource = when (id) {
        ActionId.POLISH, ActionId.TRANSLATE -> ActionInputSource.AUTO
        ActionId.GENERATE_REPLY -> ActionInputSource.READING
    }

    fun outputModeFor(id: ActionId): ActionOutputMode = when (id) {
        ActionId.GENERATE_REPLY -> ActionOutputMode.REPLACE_INPUT
        else -> ActionOutputMode.REPLACE_INPUT
    }

    /** Builds a brand-new custom action pre-filled from a built-in action. Never mutates the built-in. */
    fun fromBuiltin(
        id: ActionId,
        params: ActionParameters,
        newId: String,
        name: String,
        icon: String,
    ): CustomAction = CustomAction(
        id = newId,
        name = name,
        icon = icon,
        prompt = promptFor(id, params),
        inputSource = inputSourceFor(id),
        enabled = true,
        outputMode = outputModeFor(id),
    )
}
