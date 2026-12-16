package club.xiaojiawei.hs.app.update

import club.xiaojiawei.hs.app.bean.DownloaderParam
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.ARG_UPDATE
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.PROJECT_NAME
import club.xiaojiawei.hs.app.consts.ROOT_PATH
import club.xiaojiawei.hs.app.consts.SoftRunModeEnum
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.common.util.ReleaseVersion
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.LRunnable
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.host.update.ReleaseCheckCoordinator
import club.xiaojiawei.hs.host.update.ReleaseCheckKey
import club.xiaojiawei.hs.host.update.ReleaseCheckResult
import club.xiaojiawei.hs.host.update.ReleaseCheckSchedule
import club.xiaojiawei.hs.host.update.ReleaseDownloadProgress
import club.xiaojiawei.hs.host.update.ReleaseRepositoryEnum
import club.xiaojiawei.hs.host.update.ReleaseUpdate
import javafx.beans.property.ReadOnlyBooleanProperty
import javafx.beans.property.ReadOnlyBooleanWrapper
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit


/**
 * 脚本版本监听器，定时查看是否需要更新
 * @author 肖嘉威
 * @date 2023/9/17 21:49
 */
object VersionListener {
    private val updateService = WindowsUpdateService()
    private val releaseChecks = ReleaseCheckCoordinator(
        readCached = ::readCachedRelease,
        writeCached = ::writeCachedRelease,
        readNotified = { ConfigUtil.getObject(ConfigEnum.NOTIFIED_UPDATE_VERSIONS, String::class.java) },
        writeNotified = { ConfigUtil.putObject(ConfigEnum.NOTIFIED_UPDATE_VERSIONS, it) },
    )

    const val VERSION_FILE_FLAG_NAME = "downloaded.flag"

    private var checkVersionTask: ScheduledFuture<*>? = null

    val currentRelease: Release = Release()

    @Volatile
    private var publishedRelease: Pair<ReleaseCheckKey, ReleaseUpdate>? = null

    val latestRelease: ReleaseUpdate?
        get() = publishedRelease?.takeIf { it.first == checkSettings().key }?.second

    /**
     * 能否升级
     */
    private val canUpdateProperty: ReadOnlyBooleanWrapper = ReadOnlyBooleanWrapper(false)

    val canUpdate: Boolean
        get() = latestRelease != null

    fun canUpdateReadOnlyProperty(): ReadOnlyBooleanProperty = canUpdateProperty.readOnlyProperty

    /**
     * 正在升级中
     */
    private val updatingProperty: ReadOnlyBooleanWrapper = ReadOnlyBooleanWrapper(false)

    val updating: Boolean
        get() = updatingProperty.get()

    fun updatingReadOnlyProperty(): ReadOnlyBooleanProperty = updatingProperty.readOnlyProperty

    /**
     * 正在下载中
     */
    private val downloadingProperty: ReadOnlyBooleanWrapper = ReadOnlyBooleanWrapper(false)

    val downloading: Boolean
        get() = downloadingProperty.get()

    fun downloadingReadOnlyProperty(): ReadOnlyBooleanProperty = downloadingProperty.readOnlyProperty

    private var updated = false

    init {
        currentRelease.tagName = BuildInfo.VERSION
        currentRelease.isPreRelease = ReleaseVersion.parse(currentRelease.tagName)?.preview == true
        ConfigUtil.onReleaseCheckSettingsChanged {
            releaseChecks.invalidate()
            publishRelease()
        }
        WorkRuleListener.addWorkStatusListener { _, _, newValue ->
            if (!newValue) {
                if (!updated && ConfigUtil.getBoolean(ConfigEnum.AUTO_UPDATE) && canUpdate) {
                    updated = true
                    asyncDownloadLatestRelease(false, DownloaderParam()) { path ->
                        path?.let {
                            execUpdate(path)
                        } ?: let {
                            updated = false
                        }
                    }
                }
            }
        }
    }

    val launch: Unit by lazy {
        if (checkVersionTask != null) return@lazy

        publishRelease()
        val minimumInterval = TimeUnit.HOURS.toMillis(ReleaseCheckSchedule.INITIAL_DELAY_HOURS)
        checkVersionTask = EXTRA_THREAD_POOL.scheduleWithFixedDelay(LRunnable {
            if (System.currentTimeMillis() - ConfigUtil.getLong(ConfigEnum.LAST_CHECK_VERSION_TIME) >= minimumInterval &&
                (BuildInfo.SOFT_RUN_MODE != SoftRunModeEnum.FILE || ScriptStatus.programArgs.contains(ARG_UPDATE))
            ) {
                checkVersion()
            }
        }, ReleaseCheckSchedule.INITIAL_DELAY_HOURS, ReleaseCheckSchedule.INTERVAL_HOURS, TimeUnit.HOURS)
        log.info { "版本更新检测已启动" }
    }

    /**
     * 下载最新版本
     */
    fun asyncDownloadLatestRelease(
        force: Boolean,
        downloaderParam: DownloaderParam,
        callback: ((filePath: String?) -> Unit)? = null
    ) {
        latestRelease?.let {
            asyncDownloadRelease(it, force, downloaderParam, callback)
        } ?: let {
            callback?.invoke(null)
        }
    }

    /**
     * 更新版本
     */
    fun execUpdate(versionFilePath: String) {
        if (updatingProperty.get()) return

        synchronized(updatingProperty) {
            log.info { "开始更新软件【${versionFilePath}】" }
            try {
                if (updatingProperty.get()) return
                updatingProperty.set(true)

                updateService.install(File(versionFilePath), File(ROOT_PATH))
            } catch (e: Exception) {
                log.error(e) { "执行版本更新失败" }
            } finally {
                updatingProperty.set(false)
            }
        }
    }

    /**
     * 下载指定版本
     */
    fun asyncDownloadRelease(
        release: ReleaseUpdate,
        force: Boolean,
        downloaderParam: DownloaderParam,
        callback: ((filePath: String?) -> Unit)? = null
    ) {
        if (downloadingProperty.get()) return

        synchronized(downloadingProperty) {
            if (downloadingProperty.get()) return
            downloadingProperty.set(true)

            EXTRA_THREAD_POOL.submit {
                var filePath: String? = null
                try {
                    check(latestRelease == release) {
                        "更新源已更改，请重新检查更新"
                    }
                    val versionFile: File = File(ROOT_PATH, release.fileName)
                    if (!force && versionFile.exists()) {
                        filePath = versionFile.absolutePath
                    } else {
                        downloadRelease(release, versionFile, downloaderParam)
                        filePath = versionFile.absolutePath
                    }
                } catch (failure: Exception) {
                    log.error(failure) { "下载更新失败" }
                } finally {
                    downloadingProperty.set(false)
                    callback?.invoke(filePath)
                }
            }
        }

    }

    /**
     * 检查最新版本
     */
    fun checkVersion() {
        val settings = checkSettings()
        val key = settings.key
        val currentKey = { checkSettings().key }
        when (val result = releaseChecks.check(key, currentKey) {
            ConfigUtil.putLong(ConfigEnum.LAST_CHECK_VERSION_TIME, System.currentTimeMillis())
            val repository =
                ConfigExUtil.resolveUpdateSource(settings.source, settings.customDomain, settings.customUser)
            updateService.findUpdate(key.installedVersion, repository, key.preview)
        }) {
            is ReleaseCheckResult.Found -> {
                publishRelease()
                result.update?.let { update ->
                    releaseChecks.notifyOnce(key, update, currentKey) {
                        if (!ConfigUtil.getBoolean(ConfigEnum.SEND_NOTICE)) {
                            false
                        } else {
                            log.info { "有更新可用，当前版本：【${key.installedVersion}】，最新版本：【${it.version}】" }
                            SystemUtil.notice(
                                "更新日志：\n${it.notesMarkdown}",
                                "发现新版本：${it.version}",
                                "查看详情",
                                it.pageUrl,
                            )
                            true
                        }
                    }
                }
            }

            is ReleaseCheckResult.Failed -> {
                log.error(result.cause) { "检查更新失败" }
                publishRelease()
            }

            ReleaseCheckResult.Superseded -> Unit
        }
    }

    private fun publishRelease() {
        runUI {
            val key = checkSettings().key
            val update = releaseChecks.cached(key)
            publishedRelease = update?.let { key to it }
            canUpdateProperty.set(update != null)
        }
    }

    private data class CheckSettings(
        val key: ReleaseCheckKey,
        val source: String,
        val customDomain: String,
        val customUser: String,
    )

    private fun checkSettings(): CheckSettings {
        val source = ConfigUtil.getString(ConfigEnum.UPDATE_SOURCE)
        val selected = source.ifBlank { ReleaseRepositoryEnum.GITEE.label }.lowercase()
        val custom = selected == ReleaseRepositoryEnum.CUSTOM.label.lowercase()
        val customDomain = if (custom) ConfigUtil.getString(ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN).trim() else ""
        val customUser = if (custom) ConfigUtil.getString(ConfigEnum.CUSTOM_UPDATE_SERVER_USER).trim() else ""
        val sourceId = if (custom) {
            // 自定义主机和用户名共同标识发布源，避免拼接歧义。
            "$selected:${customDomain.length}:$customDomain:$customUser"
        } else selected
        val key = ReleaseCheckKey(
            currentRelease.tagName, "$PROJECT_NAME/$sourceId", ConfigUtil.getBoolean(ConfigEnum.UPDATE_DEV)
        )
        return CheckSettings(key, source, customDomain, customUser)
    }

    private fun readCachedRelease(key: ReleaseCheckKey): ReleaseUpdate? {
        val values = ConfigUtil.getArray(ConfigEnum.UPDATE_CHECK_CACHE, String::class.java) ?: return null
        if (values.size != 8 || values.take(3) != listOf(key.installedVersion, key.sourceId, key.preview.toString())) {
            return null
        }
        return ReleaseUpdate(values[3], values[4], values[5], values[6], values[7])
    }

    private fun writeCachedRelease(key: ReleaseCheckKey, update: ReleaseUpdate?) {
        val values = if (update == null) emptyList() else listOf(
            key.installedVersion, key.sourceId, key.preview.toString(),
            update.version, update.notesMarkdown, update.fileName, update.downloadUrl, update.pageUrl,
        )
        ConfigUtil.putArray(ConfigEnum.UPDATE_CHECK_CACHE, values)
    }

    private fun downloadRelease(release: ReleaseUpdate, target: File, param: DownloaderParam) {
        val progress = ReleaseDownloadProgress(param.callbackProgressStep) { percent, received, total ->
            param.downloadingCallback?.invoke(percent ?: 0.0, received, total)
        }
        updateService.download(release, target, progress)
    }
}
