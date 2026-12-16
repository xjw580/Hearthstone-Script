package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.automation.ActionConfirmationSettingsCodec
import club.xiaojiawei.hs.automation.ActionOptions
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.sdk.InteractionOptions
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

typealias ConfirmationOperationTypeEnum = club.xiaojiawei.hs.runtime.ConfirmationOperationTypeEnum
typealias ConfirmationOperationEnum = club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
typealias OperationDefaults = club.xiaojiawei.hs.runtime.OperationDefaults

internal val ConfirmationOperationEnum.choiceBorder: BorderObjectTypeEnum?
    get() = when (this) {
        ConfirmationOperationEnum.DISCOVER_READY -> BorderObjectTypeEnum.DISCOVER
        ConfirmationOperationEnum.CHOOSE_ONE_READY -> BorderObjectTypeEnum.CHOOSE_ONE
        ConfirmationOperationEnum.TRINKET_READY -> BorderObjectTypeEnum.TRINKET
        else -> null
    }

/**
 * 在请求开始时读取并固定确认设置
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
class ActionConfirmationSettings(
    private val directory: Path = DATA_DIR.resolve("visual-templates/large-screen/result-templates/settings"),
    private val read: (ConfigEnum) -> String = ConfigUtil::getString,
) {
    constructor(read: (ConfigEnum) -> String) : this(DATA_DIR.resolve("visual-templates/large-screen/result-templates/settings"), read)

    fun resolve(operation: ConfirmationOperationEnum, explicit: ConfirmationOptions?): ConfirmationOptions =
        ActionOptions.confirmation(operation, explicit) {
            defaults(operation).let { ConfirmationOptions(it.log, it.visual) }
        }

    fun resolveInteraction(operation: ConfirmationOperationEnum, explicit: InteractionOptions?): InteractionOptions =
        ActionOptions.interaction(operation, explicit, ActionOptions.interactionDefaults(defaults(operation)))

    fun resolveTimeout(operation: ConfirmationOperationEnum, explicit: Duration?): Duration =
        explicit ?: Duration.ofMillis(defaults(operation).logTimeoutMillis)

    fun defaults(operation: ConfirmationOperationEnum): OperationDefaults {
        val path = directory.resolve("${operation.settingsId}.json")
        if (Files.exists(path)) return Files.newBufferedReader(path).use {
            ActionConfirmationSettingsCodec.read(operation, it)
        }
        fun enabled(key: ConfigEnum): Boolean = read(key).toBooleanStrictOrNull()
            ?: throw IllegalStateException("确认设置必须为 true 或 false：${key.name}")

        val timeout = read(ConfigEnum.ACTION_CONFIRMATION_TIMEOUT).toLongOrNull()
            ?: throw IllegalStateException("日志确认超时必须为秒数")
        if (timeout <= 0 || timeout > Long.MAX_VALUE / 1000) throw IllegalStateException("日志确认超时必须为正数")
        val defaults = ActionOptions.defaults(operation, logTimeoutMillis = timeout * 1000)
        return when {
            operation == ConfirmationOperationEnum.ENTER_TOURNAMENT ->
                defaults.copy(visual = enabled(ConfigEnum.CONFIRM_ENTER_TOURNAMENT_VISUAL))

            operation == ConfirmationOperationEnum.PLAY_MINION ->
                defaults.copy(log = enabled(ConfigEnum.CONFIRM_PLAY_MINION_LOG))

            operation == ConfirmationOperationEnum.START_MATCHING ->
                defaults.copy(visual = enabled(ConfigEnum.CONFIRM_START_MATCHING_VISUAL))

            operation.isEmote -> defaults.copy(visual = enabled(ConfigEnum.CONFIRM_SEND_EMOTE_VISUAL))
            else -> defaults
        }
    }

    @Synchronized
    fun save(operation: ConfirmationOperationEnum, settings: OperationDefaults): Path {
        val json = ActionConfirmationSettingsCodec.write(operation, settings)
        Files.createDirectories(directory)
        return directory.resolve("${operation.settingsId}.json").also {
            Files.writeString(it, json)
        }
    }
}
