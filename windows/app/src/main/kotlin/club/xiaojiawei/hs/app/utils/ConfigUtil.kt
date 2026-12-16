package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.consts.CONFIG_PATH
import club.xiaojiawei.hs.app.enums.ConfigEnum
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.ini4j.Config
import org.ini4j.Ini
import java.io.File
import java.nio.file.Files
import java.nio.file.Path


/**
 * @author 肖嘉威
 * @date 2024/9/28 15:35
 */
object ConfigUtil {

    private val objectMapper: ObjectMapper by lazy {
        jacksonObjectMapper().apply {
            registerModule(JavaTimeModule())
        }
    }

    @Volatile
    private var releaseCheckSettingsChanged: (() -> Unit)? = null

    internal fun onReleaseCheckSettingsChanged(listener: () -> Unit) {
        releaseCheckSettingsChanged = listener
    }

    private fun ConfigEnum.affectsReleaseCheck(): Boolean = when (this) {
        ConfigEnum.UPDATE_SOURCE, ConfigEnum.UPDATE_DEV,
        ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN, ConfigEnum.CUSTOM_UPDATE_SERVER_USER -> true
        else -> false
    }

    private val configFile: File by lazy {
        Path.of(CONFIG_PATH, "script.ini").toFile()
    }

    private val CONFIG: Ini by lazy {
        Ini().apply {
            config = Config()
            if (configFile.exists()) {
                load(configFile)
            }
            if (WorkRuleMigration.migrate(this, ConfigEnum.WORK_TIME_RULE_SET.defaultValue)) {
                Files.createDirectories(configFile.toPath().parent)
                store(configFile)
            }
        }
    }


    /* *************************************************************************
     *                                                                         *
     * 公共方法                                                                 *
     *                                                                         *
     **************************************************************************/

    /**
     * 存储字符串
     */
    fun putString(key: ConfigEnum, value: String, store: Boolean = true) {
        val releaseCheckChanged = key.affectsReleaseCheck() && getString(key) != value
        CONFIG.put(key.group.name, key.name, value)
        if (releaseCheckChanged) releaseCheckSettingsChanged?.invoke()
        if (store) {
            store()
        }
    }

    /**
     * 读取字符串
     */
    fun getString(key: ConfigEnum): String {
        return CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue
    }

    /**
     * 存储整型数字
     */
    fun putInt(key: ConfigEnum, value: Int, store: Boolean = true) {
        CONFIG.put(key.group.name, key.name, value)
        if (store) {
            store()
        }
    }

    /**
     * 读取整型数字
     */
    fun getInt(key: ConfigEnum): Int {
        return (CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue).toIntOrNull()
            ?: key.defaultValue.toIntOrNull()
            ?: 0
    }

    /**
     * 存储长整型数字
     */
    fun putLong(key: ConfigEnum, value: Long, store: Boolean = true) {
        CONFIG.put(key.group.name, key.name, value)
        if (store) {
            store()
        }
    }

    /**
     * 读取长整型数字
     */
    fun getLong(key: ConfigEnum): Long {
        return (CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue).toLongOrNull()
            ?: key.defaultValue.toLongOrNull()
            ?: 0L
    }

    /**
     * 存储Float数字
     */
    fun putFloat(key: ConfigEnum, value: Float, store: Boolean = true) {
        CONFIG.put(key.group.name, key.name, value)
        if (store) {
            store()
        }
    }

    /**
     * 读取Float数字
     */
    fun getFloat(key: ConfigEnum): Float {
        return (CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue).toFloatOrNull()
            ?: key.defaultValue.toFloatOrNull()
            ?: 0.0f
    }

    /**
     * 存储boolean类型数据
     */
    fun putBoolean(key: ConfigEnum, value: Boolean, store: Boolean = true) {
        val releaseCheckChanged = key.affectsReleaseCheck() && getBoolean(key) != value
        CONFIG.put(key.group.name, key.name, value)
        if (releaseCheckChanged) releaseCheckSettingsChanged?.invoke()
        if (store) {
            store()
        }
    }

    /**
     * 读取boolean类型数据
     */
    fun getBoolean(key: ConfigEnum): Boolean {
        return (CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue).toBoolean()
    }

    /**
     * 存储数组类型数据
     */
    fun putArray(key: ConfigEnum, value: List<Any>, store: Boolean = true) {
        CONFIG.put(key.group.name, key.name, objectMapper.writeValueAsString(value))
        if (store) {
            store()
        }
    }

    /**
     * 读取数组类型数据
     */
    fun <T> getArray(key: ConfigEnum, clazz: Class<T>): MutableList<T>? {
        val value = CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue
        return try {
            objectMapper.readValue(
                value,
                objectMapper.typeFactory.constructCollectionType(MutableList::class.java, clazz)
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 存储任意类型数据
     */
    fun putObject(key: ConfigEnum, value: Any, store: Boolean = true) {
        CONFIG.put(key.group.name, key.name, objectMapper.writeValueAsString(value))
        if (store) {
            store()
        }
    }

    /**
     * 读取任意类型数据
     */
    fun <T> getObject(key: ConfigEnum, clazz: Class<T>): T? {
        val value = CONFIG[key.group.name]?.get(key.name) ?: key.defaultValue
        return try {
            objectMapper.readValue(value, clazz)
        } catch (e: Exception) {
            null
        }
    }

    fun remove(key: ConfigEnum) {
        val removed = CONFIG[key.group.name]?.remove(key.name)
        if (removed != null && key.affectsReleaseCheck()) releaseCheckSettingsChanged?.invoke()
    }

    /**
     * 清除数据
     */
    fun clear(store: Boolean = true) {
        CONFIG.clear()
        WorkRuleMigration.migrate(CONFIG, ConfigEnum.WORK_TIME_RULE_SET.defaultValue)
        releaseCheckSettingsChanged?.invoke()
        if (store) {
            store()
        }
    }

    fun store() {
        Files.createDirectories(configFile.toPath().parent)
        CONFIG.store(configFile)
    }

}

fun ConfigEnum.getBoolean() = ConfigUtil.getBoolean(this)

fun ConfigEnum.getString() = ConfigUtil.getString(this)

fun ConfigEnum.getInt() = ConfigUtil.getInt(this)

fun ConfigEnum.getLong() = ConfigUtil.getLong(this)

fun ConfigEnum.getFloat() = ConfigUtil.getFloat(this)

fun <T> ConfigEnum.getArray(clazz: Class<T>) = ConfigUtil.getArray(this, clazz)

fun <T> ConfigEnum.getObject(clazz: Class<T>) = ConfigUtil.getObject(this, clazz)

fun ConfigEnum.putBoolean(value: Boolean, store: Boolean = true) = ConfigUtil.putBoolean(this, value, store)

fun ConfigEnum.putString(value: String, store: Boolean = true) = ConfigUtil.putString(this, value, store)

fun ConfigEnum.putInt(value: Int, store: Boolean = true) = ConfigUtil.putInt(this, value, store)

fun ConfigEnum.putLong(value: Long, store: Boolean = true) = ConfigUtil.putLong(this, value, store)

fun ConfigEnum.putFloat(value: Float, store: Boolean = true) = ConfigUtil.putFloat(this, value, store)

fun ConfigEnum.putArray(value: List<Any>, store: Boolean = true) = ConfigUtil.putArray(this, value, store)

fun ConfigEnum.putObject(value: Any, store: Boolean = true) = ConfigUtil.putObject(this, value, store)

fun ConfigEnum.remove() = ConfigUtil.remove(this)