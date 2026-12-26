package com.example.hoverlet.actions

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.actionsDataStore by preferencesDataStore(
    name = "hoverlet_actions",
    produceMigrations = { listOf(RemoveLegacyGrammarMigration) },
)

private object RemoveLegacyGrammarMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean {
        val customHasId = ActionSerialization.decodeCustom(currentData[Keys.custom]).any { it.id == "fix_grammar" }
        return !customHasId && (
            "fix_grammar" in ActionSerialization.decodeOrder(currentData[Keys.order]) ||
                "fix_grammar" in ActionSerialization.decodeEnabled(currentData[Keys.enabled])
            )
    }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val migrated = ActionSerialization.migrateLegacyGrammar(
            ActionSerialization.decodeOrder(currentData[Keys.order]),
            ActionSerialization.decodeEnabled(currentData[Keys.enabled]),
            ActionSerialization.decodeCustom(currentData[Keys.custom]),
        )
        if (migrated.order == ActionSerialization.decodeOrder(currentData[Keys.order]) &&
            migrated.enabled == ActionSerialization.decodeEnabled(currentData[Keys.enabled])) return currentData

        return currentData.asMap().entries.fold(mutablePreferencesOf()) { acc, (key, value) ->
            when (key.name) {
                Keys.order.name -> acc.apply { this[Keys.order] = ActionSerialization.encodeOrder(migrated.order) }
                Keys.enabled.name -> acc.apply { this[Keys.enabled] = ActionSerialization.encodeEnabled(migrated.enabled) }
                else -> acc.apply { copyPreference(this, key, value) }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun copyPreference(target: MutablePreferences, key: Preferences.Key<*>, value: Any) {
        target[key as Preferences.Key<Any>] = value
    }

    override suspend fun cleanUp() = Unit
}

/** Pure serialization for persisted action state; line-based so it is unit-testable on the JVM. */
object ActionSerialization {
    private const val SEP = "\u001F"

    fun encodeOrder(order: List<String>): String = order.joinToString("\n")
    fun decodeOrder(raw: String?): List<String> =
        raw.orEmpty().split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    fun encodeEnabled(map: Map<String, Boolean>): String =
        map.entries.joinToString("\n") { "${it.key}$SEP${it.value}" }
    fun decodeEnabled(raw: String?): Map<String, Boolean> =
        raw.orEmpty().split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split(SEP)
            if (parts.size != 2) null else parts[0] to (parts[1].toBooleanStrictOrNull() ?: return@mapNotNull null)
        }.toMap()

    private fun sanitize(value: String) = value.replace("\n", " ").replace(SEP, " ")

    fun encodeCustom(actions: List<CustomAction>): String = actions.joinToString("\n") { a ->
        listOf(
            a.id, a.name, a.icon, a.prompt, a.inputSource.serialized, a.enabled.toString(),
            a.outputMode.serialized,
        ).joinToString(SEP) { sanitize(it) }
    }

    /** Old 6-field records (no output mode) decode with the REPLACE_INPUT default. */
    fun decodeCustom(raw: String?): List<CustomAction> =
        raw.orEmpty().split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
            val p = line.split(SEP)
            if (p.size < 6) return@mapNotNull null
                CustomAction(
                id = p[0], name = p[1], icon = p[2].ifBlank { "✨" }, prompt = p[3],
                inputSource = ActionInputSource.fromSerialized(p[4]), enabled = p[5].toBooleanStrictOrNull() ?: true,
                // Six-field legacy records historically replaced input; keep that behavior only when unambiguous.
                outputMode = p.getOrNull(6)?.let(ActionOutputMode::fromSerialized) ?: ActionOutputMode.REPLACE_INPUT,
            ).let { action -> action.copy(outputMode = action.safeOutputMode()) }
        }

    fun decodeParameters(raw: String?): ActionParameters = decodeParams(raw)

    fun encodeParameters(parameters: ActionParameters): String = encodeParams(parameters)

    fun defaultOrder(): List<String> = ActionId.entries.map { it.serialized }

    data class GrammarMigrationResult(val order: List<String>, val enabled: Map<String, Boolean>)

    /** Removes the retired built-in marker, preserving a user action that happens to share its ID. */
    fun migrateLegacyGrammar(
        order: List<String>,
        enabled: Map<String, Boolean>,
        custom: List<CustomAction>,
    ): GrammarMigrationResult = if (custom.any { it.id == "fix_grammar" }) {
        GrammarMigrationResult(order, enabled)
    } else {
        GrammarMigrationResult(order.filterNot { it == "fix_grammar" }, enabled.filterKeys { it != "fix_grammar" })
    }

    /** Ensures built-in IDs are present (once) in canonical order if missing, preserving custom order. */
    fun normalizeOrder(raw: List<String>, customIds: List<String>): List<String> {
        val builtins = ActionId.entries.map { it.serialized }
        val known = builtins + customIds
        val result = raw.filter { it in known }.distinct().toMutableList()
        builtins.forEach { if (it !in result) result.add(it) }
        customIds.forEach { if (it !in result) result.add(it) }
        return result
    }

    /** Moves an entry from [from] to [to] (both index positions clamped to valid range). */
    fun reorder(order: List<String>, from: Int, to: Int): List<String> {
        if (order.isEmpty()) return order
        val source = from.coerceIn(order.indices)
        val target = to.coerceIn(order.indices)
        if (source == target) return order
        val result = order.toMutableList()
        val moved = result.removeAt(source)
        result.add(target, moved)
        return result
    }

    /** App drafts apply their changed fields over the latest value, preserving concurrent overlay edits. */
    fun mergeParameterEdits(latest: ActionParameters, original: ActionParameters, edited: ActionParameters): ActionParameters = latest.copy(
        polishLevel = edited.polishLevel.takeIf { it != original.polishLevel } ?: latest.polishLevel,
        translateMode = edited.translateMode.takeIf { it != original.translateMode } ?: latest.translateMode,
        translateLangA = edited.translateLangA.takeIf { it != original.translateLangA } ?: latest.translateLangA,
        translateLangB = edited.translateLangB.takeIf { it != original.translateLangB } ?: latest.translateLangB,
        translateFixedTarget = edited.translateFixedTarget.takeIf { it != original.translateFixedTarget } ?: latest.translateFixedTarget,
        translateSelectionMode = edited.translateSelectionMode.takeIf { it != original.translateSelectionMode } ?: latest.translateSelectionMode,
        replyLength = edited.replyLength.takeIf { it != original.replyLength } ?: latest.replyLength,
        replyPersonalStyle = edited.replyPersonalStyle.takeIf { it != original.replyPersonalStyle } ?: latest.replyPersonalStyle,
        replyDefaultStyleId = edited.replyDefaultStyleId.takeIf { it != original.replyDefaultStyleId } ?: latest.replyDefaultStyleId,
        recentTranslateTargets = run {
            val chosen = when {
                edited.translateMode == TranslateMode.FIXED && edited.translateFixedTarget != original.translateFixedTarget -> edited.translateFixedTarget
                edited.translateMode == TranslateMode.SMART_SWITCH && edited.translateLangB != original.translateLangB -> edited.translateLangB
                else -> null
            }?.let(com.example.hoverlet.i18n.LanguageCatalog::canonicalize)
            if (chosen == null) latest.recentTranslateTargets
            else (listOf(chosen) + latest.recentTranslateTargets.filterNot { it == chosen }).take(3)
        },
    )
}

data class ReplyPreferences(
    val favorites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
) {
    fun isFavorite(styleId: String): Boolean = styleId in favorites

    fun toggledFavorite(styleId: String): ReplyPreferences =
        if (styleId in favorites) copy(favorites = favorites - styleId) else copy(favorites = favorites + styleId)

    fun withRecent(styleId: String): ReplyPreferences =
        copy(recent = (listOf(styleId) + recent.filter { it != styleId }).take(MAX_RECENT_STYLES))

    companion object {
        const val MAX_RECENT_STYLES = 5
    }
}

data class ActionsState(
    val order: List<String> = ActionSerialization.defaultOrder(),
    val enabled: Map<String, Boolean> = emptyMap(),
    val custom: List<CustomAction> = emptyList(),
    val parameters: ActionParameters = ActionParameters(),
) {
    fun isEnabled(id: String): Boolean = enabled[id] ?: true
    fun customById(id: String): CustomAction? = custom.firstOrNull { it.id == id }
    /** Ordered list of built-in + custom entries with enabled flags applied. */
    fun orderedEntries(): List<ActionEntry> = ActionSerialization.normalizeOrder(order, custom.map { it.id }).mapNotNull { id ->
        val builtin = ActionId.fromSerialized(id)
        if (builtin != null) ActionEntry.Builtin(builtin, isEnabled(id))
        else customById(id)?.let { ActionEntry.Custom(it.copy(enabled = it.enabled && isEnabled(id))) }
    }
}

sealed interface ActionEntry {
    data class Builtin(val id: ActionId, val enabled: Boolean) : ActionEntry
    data class Custom(val action: CustomAction) : ActionEntry
}

private object Keys {
    val order = stringPreferencesKey("action_order")
    val enabled = stringPreferencesKey("action_enabled")
    val custom = stringPreferencesKey("action_custom")
    val params = stringPreferencesKey("action_parameters")
    val replyFavorites = stringPreferencesKey("reply_favorite_styles")
    val replyRecent = stringPreferencesKey("reply_recent_styles")
}

class ActionsRepository(private val context: Context) {
    val state: Flow<ActionsState> = context.actionsDataStore.data.map { it.toState() }

    val replyPreferences: Flow<ReplyPreferences> = context.actionsDataStore.data.map { it.toReplyPreferences() }

    suspend fun update(transform: (MutableActions) -> Unit) {
        context.actionsDataStore.edit { p -> MutableActions.from(p).apply(transform).writeTo(p) }
    }

    /** Applies a translation edit to the latest DataStore value inside its serialized transaction. */
    suspend fun updateTranslationParameters(transform: (ActionParameters) -> ActionParameters) {
        context.actionsDataStore.edit { preferences ->
            val latest = decodeParams(preferences[Keys.params])
            preferences[Keys.params] = encodeParams(transform(latest).normalizedTranslationRecents())
        }
    }

    /** Merges only fields changed in an app draft, preserving concurrent overlay edits to other fields. */
    suspend fun saveTranslationDraft(original: ActionParameters, edited: ActionParameters) {
        updateTranslationParameters { latest ->
            ActionSerialization.mergeParameterEdits(latest, original, edited)
        }
    }

    suspend fun recordRecentTranslationTarget(languageCode: String) {
        val canonical = com.example.hoverlet.i18n.LanguageCatalog.canonicalize(languageCode) ?: return
        updateTranslationParameters { latest ->
            latest.copy(recentTranslateTargets = (listOf(canonical) + latest.recentTranslateTargets.filterNot { it == canonical }).take(3))
        }
    }

    suspend fun setEnabled(actionId: String, enabled: Boolean) = update { m ->
        m.enabled[actionId] = enabled
        val customIndex = m.custom.indexOfFirst { it.id == actionId }
        if (customIndex >= 0) m.custom[customIndex] = m.custom[customIndex].copy(enabled = enabled)
    }
    suspend fun removeCustom(id: String) = update {
        it.custom.removeAll { custom -> custom.id == id }
        it.order.removeAll { it == id }
        it.enabled.remove(id)
    }
    suspend fun saveCustom(action: CustomAction) = update { m ->
        val index = m.custom.indexOfFirst { it.id == action.id }
        val savedAction = action.copy(
            enabled = if (index >= 0) {
                m.custom[index].enabled && (m.enabled[action.id] ?: true)
            } else action.enabled,
        ).let { normalized -> normalized.copy(outputMode = normalized.safeOutputMode()) }
        if (index >= 0) m.custom[index] = savedAction else m.custom.add(savedAction)
        m.enabled[action.id] = savedAction.enabled
        if (action.id !in m.order) m.order.add(action.id)
    }
    suspend fun restoreDefaults() = update { m ->
        val customEnabled = m.custom.associate { action ->
            action.id to (action.enabled && (m.enabled[action.id] ?: true))
        }
        val customIds = m.order.filter { id -> m.custom.any { it.id == id } } +
            m.custom.map { it.id }.filterNot { it in m.order }
        m.order = (ActionSerialization.defaultOrder() + customIds.distinct()).toMutableList()
        m.enabled.keys.removeAll { it !in customEnabled }
        customEnabled.forEach { (id, enabled) -> m.enabled[id] = enabled }
        m.custom.indices.forEach { index ->
            val action = m.custom[index]
            m.custom[index] = action.copy(enabled = customEnabled.getValue(action.id))
        }
        m.parameters = ActionParameters()
    }

    suspend fun moveAction(id: String, toIndex: Int) = update { m ->
        val from = m.order.indexOf(id)
        if (from >= 0) m.order = ActionSerialization.reorder(m.order, from, toIndex).toMutableList()
    }

    suspend fun toggleFavoriteStyle(styleId: String): Boolean {
        var nowFavorite = false
        context.actionsDataStore.edit { p ->
            val current = p.toReplyPreferences()
            val next = current.toggledFavorite(styleId)
            nowFavorite = styleId in next.favorites
            p[Keys.replyFavorites] = ActionSerialization.encodeOrder(next.favorites)
        }
        return nowFavorite
    }

    suspend fun recordRecentStyle(styleId: String) {
        context.actionsDataStore.edit { p ->
            val next = p.toReplyPreferences().withRecent(styleId)
            p[Keys.replyRecent] = ActionSerialization.encodeOrder(next.recent)
        }
    }
}

class MutableActions(
    var order: MutableList<String>,
    val enabled: MutableMap<String, Boolean>,
    val custom: MutableList<CustomAction>,
    var parameters: ActionParameters,
) {
    fun writeTo(p: MutablePreferences) {
        p[Keys.order] = ActionSerialization.encodeOrder(order)
        p[Keys.enabled] = ActionSerialization.encodeEnabled(enabled)
        p[Keys.custom] = ActionSerialization.encodeCustom(custom)
        p[Keys.params] = encodeParams(parameters)
    }

    companion object {
        fun from(p: Preferences): MutableActions {
            val rawOrder = ActionSerialization.decodeOrder(p[Keys.order])
            val custom = ActionSerialization.decodeCustom(p[Keys.custom])
            val order = ActionSerialization.normalizeOrder(rawOrder, custom.map { it.id }).toMutableList()
            return MutableActions(
                order = order,
                enabled = ActionSerialization.decodeEnabled(p[Keys.enabled]).toMutableMap(),
                custom = custom.toMutableList(),
                parameters = decodeParams(p[Keys.params]),
            )
        }
    }
}

private fun Preferences.toState() = ActionsState(
    order = ActionSerialization.normalizeOrder(
        ActionSerialization.decodeOrder(this[Keys.order]),
        ActionSerialization.decodeCustom(this[Keys.custom]).map { it.id },
    ),
    enabled = ActionSerialization.decodeEnabled(this[Keys.enabled]),
    custom = ActionSerialization.decodeCustom(this[Keys.custom]),
    parameters = decodeParams(this[Keys.params]),
)

private fun Preferences.toReplyPreferences() = ReplyPreferences(
    favorites = ActionSerialization.decodeOrder(this[Keys.replyFavorites]),
    recent = ActionSerialization.decodeOrder(this[Keys.replyRecent]).take(ReplyPreferences.MAX_RECENT_STYLES),
)

private fun encodeParams(p: ActionParameters): String = listOf(
    p.polishLevel.serialized,
    p.translateMode.serialized,
    p.translateLangA,
    p.translateLangB,
    p.translateFixedTarget,
    p.replyLength,
    p.replyPersonalStyle,
    p.replyDefaultStyleId,
    p.translateSelectionMode.serialized,
    p.recentTranslateTargets.joinToString(","),
).joinToString("\u001F")

private fun decodeParams(raw: String?): ActionParameters {
    val parts = raw.orEmpty().split("\u001F")
    if (parts.size < 7) return ActionParameters()
    // Legacy display-name values are mapped to canonical codes; unrecognized non-empty values
    // (e.g. legacy free-text custom languages) are preserved verbatim so they are never silently
    // reinterpreted as the system language or English. Only blank values fall back to defaults.
    return ActionParameters(
        polishLevel = PolishLevel.fromSerialized(parts[0]),
        translateMode = TranslateMode.fromSerialized(parts[1]),
        translateLangA = parts[2].takeIf(String::isNotBlank)?.let(com.example.hoverlet.i18n.LanguageCatalog::canonicalOrCustom) ?: "SYSTEM",
        translateLangB = parts[3].takeIf(String::isNotBlank)?.let(com.example.hoverlet.i18n.LanguageCatalog::canonicalOrCustom) ?: "en",
        translateFixedTarget = parts[4].takeIf(String::isNotBlank)?.let(com.example.hoverlet.i18n.LanguageCatalog::canonicalOrCustom) ?: "en",
        replyLength = parts[5].ifBlank { "Auto" },
        replyPersonalStyle = parts[6],
        replyDefaultStyleId = parts.getOrNull(7)?.takeIf { id -> ReplyStyleCatalog.styles.any { it.id == id } } ?: "auto",
        translateSelectionMode = TranslateSelectionMode.fromSerialized(parts.getOrNull(8)),
        recentTranslateTargets = parts.getOrNull(9).orEmpty().split(",")
            .mapNotNull(com.example.hoverlet.i18n.LanguageCatalog::canonicalize)
            .distinct()
            .take(3),
    )
}

private fun ActionParameters.normalizedTranslationRecents(): ActionParameters = copy(
    recentTranslateTargets = recentTranslateTargets.mapNotNull(com.example.hoverlet.i18n.LanguageCatalog::canonicalize).distinct().take(3),
)
