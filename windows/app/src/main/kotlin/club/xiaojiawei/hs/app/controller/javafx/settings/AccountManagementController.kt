package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.controls.ico.FileIco
import club.xiaojiawei.controls.ico.OKIco
import club.xiaojiawei.hs.app.auth.AuthError
import club.xiaojiawei.hs.app.auth.AuthErrorCodeEnum
import club.xiaojiawei.hs.app.auth.AuthEvent
import club.xiaojiawei.hs.app.auth.AuthEventKindEnum
import club.xiaojiawei.hs.app.auth.AuthException
import club.xiaojiawei.hs.app.auth.AuthOperation
import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.auth.BrowserOptions
import club.xiaojiawei.hs.app.auth.BrowserTypeEnum
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.auth.LoginProfileInfo
import club.xiaojiawei.hs.app.auth.LoginSettings
import club.xiaojiawei.hs.app.auth.OperationStatusEnum
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.controller.javafx.settings.view.AccountManagementView
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.auth.AccountProfileArchive
import club.xiaojiawei.kt.controls.messageDialog
import club.xiaojiawei.kt.dsl.StyleSize
import club.xiaojiawei.kt.dsl.button
import club.xiaojiawei.kt.dsl.comboBox
import club.xiaojiawei.kt.dsl.config
import club.xiaojiawei.kt.dsl.hbox
import club.xiaojiawei.kt.dsl.textField
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import club.xiaojiawei.kt.ext.runUILater
import javafx.beans.binding.Bindings
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.control.ListCell
import javafx.scene.input.ContextMenuEvent
import javafx.stage.DirectoryChooser
import javafx.stage.FileChooser
import java.io.Closeable
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.Executors

private val SessionExpiryTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * 账号管理界面
 * @author 肖嘉威
 * @date 2026/11/8 18:09
 */
class AccountManagementController : AccountManagementView(), Initializable, StageHook, Closeable {

    private val executor = Executors.newSingleThreadExecutor { action ->
        Thread(action, "BattleNetAuth settings").apply { isDaemon = true }
    }
    private var subscription: Closeable? = null
    private var progress: ProgressModal.ProgressContext? = null
    private var authenticationProgress: ProgressModal.ProgressContext? = null
    private var operationId: String? = null
    private var loadedProfileRoot: String? = null
    private var busy = false
    private var switchingAccount = false
    private var disposed = false
    private var applied: LoginProfile? = null

    internal var loadProfiles: (String) -> List<LoginProfileInfo> = BattleNetAuthService::listProfiles
    internal var beginLogin: (BrowserOptions, String) -> AuthOperation = BattleNetAuthService::startNewLogin
    internal var finishLogin: (String) -> AuthOperation = BattleNetAuthService::completeNewLogin
    internal var abortLogin: (String) -> AuthOperation = BattleNetAuthService::cancelOperation
    internal var resumeLogin: (LoginProfile, BrowserOptions) -> AuthOperation = BattleNetAuthService::resumeProfileLogin

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        val saved = BattleNetAuthService.settings()
        profileRoot.text = saved.profileRoot.ifBlank { LoginSettings().profileRoot }
        startWithoutBattleNet.status = ConfigUtil.getBoolean(ConfigEnum.START_WITHOUT_BATTLE_NET)
        startWithoutBattleNet.statusProperty().addListener { _, _, enabled ->
            ConfigUtil.putBoolean(ConfigEnum.START_WITHOUT_BATTLE_NET, enabled)
        }
        profiles.setCellFactory {
            object : ListCell<LoginProfileInfo>() {

                private lateinit var displayName: Label
                private lateinit var message: Label
                private lateinit var expiryLabel: Label
                private lateinit var selectedIco: Node

                private val displayNode by lazy {
                    hbox {
                        alignLeft()
                        spacing(10.0)
                        addVBox {
                            hgrowAlways()
                            spacing(3.0)
                            addLabel {
                                displayName = instance()
                                styleClass("login-profile-name")
                            }
                            addVBox {
                                addLabel {
                                    message = instance()
                                    styleClass("login-muted")
                                }
                                addLabel {
                                    expiryLabel = instance()
                                }
                            }
                        }
                        selectedIco = OKIco().config { scale(1.4) }
                        add {
                            selectedIco
                        }
                    }
                }

                override fun updateItem(item: LoginProfileInfo?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = null
                    graphic = null
                    tooltip = null
                    if (empty || item == null) return

                    val ref = item.profile
                    graphic = displayNode
                    displayName.text = item.displayName
                    val summary = when (val reason = item.invalidReason) {
                        null, AuthErrorCodeEnum.SESSION_EXPIRED -> "${item.battleTag.orEmpty()} · ID ${item.accountId}"
                        else -> reason.message
                    }
                    val expiresAt = item.sessionExpiresAt
                    val expired = expiresAt != null && expiresAt <= Instant.now()
                    val expiry = expiresAt
                        ?.let { "有效期至 ${SessionExpiryTimeFormat.format(it.atZone(ZoneId.systemDefault()))}" }
                        ?: "有效期未知"
                    message.text = summary
                    expiryLabel.text = if (expired) "$expiry · 已过期" else expiry
                    expiryLabel.styleClass.setAll("label", if (expired) "login-expired" else "login-muted")
                    selectedIco.isVisible = ref == applied
                    selectedIco.isManaged = ref == applied
                }
            }
        }
        profiles.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED) { event ->
            if (!event.isKeyboardTrigger) {
                var target = event.target as? Node
                while (target != null && target !== profiles && target !is ListCell<*>) {
                    target = target.parent
                }
                if (target is ListCell<*> && !target.isEmpty) {
                    profiles.selectionModel.select(target.index)
                } else {
                    profiles.selectionModel.clearSelection()
                }
            }
        }
        profiles.selectionModel.selectedItemProperty().addListener { _, _, _ -> updateControls() }
        profileRoot.textProperty().addListener { _, _, _ -> invalidateProfiles() }
        updateControls()
    }

    @FXML
    private fun refreshProfileList() {
        refreshProfiles()
    }

    @FXML
    private fun createProfile() {
        val root = profileDirectory() ?: return
        val nameInput = textField {
            style()
            promptText("配置名称（留空使用 BattleTag）")
            hgrowAlways()
        }
        val choice = comboBox<BrowserTypeEnum> {
            style()
            items(BrowserTypeEnum.entries)
            value(BattleNetAuthService.settings().browser)
            converter(toString = { it?.displayName.orEmpty() })
        }
        messageDialog(rootPane) {
            heading("新建配置")
            content(hbox {
                spacing(10.0)
                addAll(choice, nameInput)
            })
            cancelButton()
            button("打开浏览器") {
                style()
                defaultButton()
                settings {
                    disableProperty().bind(Bindings.createBooleanBinding({
                        nameInput.text.trim().length > 100
                    }, nameInput.textProperty()))
                }
                onAction {
                    val type = choice.value
                    val opt = BrowserOptions(type, detectBrowserPath(type), root)
                    val name = nameInput.text.trim()
                    task("打开登录浏览器", {
                        beginLogin(opt, name).also {
                            if (it.status == OperationStatusEnum.FAILED) throw AuthException(
                                it.error ?: AuthError(AuthErrorCodeEnum.AUTH_FAILED)
                            )
                            storeOptions(opt)
                        }
                    }) { result ->
                        operationId = result.operationId
                    }
                }
            }
        }.show { nameInput.requestFocus() }
    }

    @FXML
    private fun useProfile() {
        profiles.selectionModel.selectedItem?.let { selectProfile(it.profile) }
    }

    @FXML
    private fun updateProfile() {
        val ref = profiles.selectionModel.selectedItem?.profile ?: return
        val choice = comboBox<BrowserTypeEnum> {
            style()
            items(BrowserTypeEnum.entries)
            value(BattleNetAuthService.settings().browser)
            converter(toString = { it?.displayName.orEmpty() })
        }
        messageDialog(rootPane) {
            heading("更新账号信息")
            content(choice)
            cancelButton()
            okButton("打开浏览器") {
                val type = choice.value
                val opt = BrowserOptions(type, detectBrowserPath(type), ref.profileRoot)
                task("打开账号信息更新页面", {
                    resumeLogin(ref, opt).also {
                        if (it.status == OperationStatusEnum.FAILED) throw AuthException(
                            it.error ?: AuthError(AuthErrorCodeEnum.AUTH_FAILED)
                        )
                        storeOptions(opt)
                    }
                }) { result ->
                    operationId = result.operationId
                }
            }
        }.show { choice.requestFocus() }
    }

    @FXML
    private fun switchProfile() {
        profiles.selectionModel.selectedItem?.let { selectProfile(it.profile, true) }
    }

    @FXML
    private fun renameProfile() {
        val item = profiles.selectionModel.selectedItem ?: return
        val nameInput = textField {
            style()
            text(item.displayName)
            promptText("配置别名")
        }
        messageDialog(rootPane) {
            heading("设置别名")
            content(nameInput)
            cancelButton()
            button("保存") {
                styleSuccess()
                defaultButton()
                settings {
                    disableProperty().bind(Bindings.createBooleanBinding({
                        nameInput.text.trim().let { it.isEmpty() || it.length > 100 }
                    }, nameInput.textProperty()))
                }
                onAction {
                    val name = nameInput.text.trim()
                    task("保存配置别名", { BattleNetAuthService.renameProfile(item.profile, name) }) { updated ->
                        val index = profiles.items.indexOfFirst { it.profile == item.profile }
                        if (index >= 0) {
                            profiles.items[index] = updated
                            profiles.selectionModel.select(index)
                        }
                        notificationManager.showSuccess("配置别名已保存", 1)
                    }
                }
            }
        }.show {
            nameInput.requestFocus()
            nameInput.selectAll()
        }
    }

    @FXML
    private fun importProfile() {
        val root = Path.of(profileDirectory() ?: return)
        val file = accountFileChooser("导入账号配置").showOpenDialog(rootPane.scene?.window) ?: return
        task("导入账号配置", {
            val prepared = file.inputStream().use { AccountProfileArchive.prepareImport(it) }
            val conflict = try {
                AccountProfileArchive.importProfile(root, prepared)
                null
            } catch (conflict: AccountProfileArchive.ProfileExists) {
                conflict
            }
            prepared to conflict
        }, failure = ::reportAccountTransfer) { (prepared, conflict) ->
            if (conflict == null) finishProfileImport()
            else messageDialog(rootPane) {
                heading("覆盖账号配置？")
                content("「${conflict.displayName}」已存在。覆盖后，将使用导入文件中的配置和登录会话。")
                cancelButton()
                button("覆盖") {
                    styleError()
                    onAction {
                        task("导入账号配置", {
                            BattleNetAuthService.overwriteProfileArchive(root, prepared)
                        }, failure = ::reportAccountTransfer) { finishProfileImport() }
                    }
                }
            }.show()
        }
    }

    private fun finishProfileImport() {
        notificationManager.showSuccess("账号配置已导入", 2)
        refreshProfiles()
    }

    @FXML
    private fun exportProfile() {
        val items = profiles.items.toList()
        if (items.isEmpty()) return
        val selected = profiles.selectionModel.selectedItem?.takeIf { it in items } ?: items.first()
        val choice = comboBox<LoginProfileInfo> {
            style()
            items(items)
            value(selected)
            converter(toString = { item -> item?.let { "${it.displayName} · ${it.battleTag.orEmpty()}" }.orEmpty() })
        }
        messageDialog(rootPane) {
            heading("导出账号配置")
            content(choice)
            cancelButton()
            okButton("导出") { choice.value?.let(::saveProfileArchive) }
        }.show { choice.requestFocus() }
    }

    private fun saveProfileArchive(item: LoginProfileInfo) {
        val ref = item.profile
        val file = accountFileChooser("导出账号配置").apply {
            initialFileName = "battlenet-account-${ref.profileId}.zip"
        }.showSaveDialog(rootPane.scene?.window) ?: return
        task("导出账号配置", {
            val destination = file.toPath().toAbsolutePath()
            val staging = Files.createTempFile(destination.parent, ".battlenet-account-", ".zip")
            try {
                Files.newOutputStream(staging).use {
                    AccountProfileArchive.export(Path.of(ref.profileRoot).resolve(ref.profileId), it)
                }
                Files.move(staging, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(staging)
            }
        }, failure = ::reportAccountTransfer) {
            notificationManager.showSuccess("账号配置已导出", button {
                +"打开所在位置"
                style(styleSize = StyleSize.SMALL)
                graphic { FileIco() }
                onAction {
                    SystemUtil.openFileAndSelect(file)
                }
            },3)
        }
    }

    private fun accountFileChooser(heading: String) = FileChooser().apply {
        title = heading
        extensionFilters.add(FileChooser.ExtensionFilter("账号配置 ZIP", "*.zip"))
    }

    private fun reportAccountTransfer(failure: Throwable) {
        notificationManager.showError(failure.localizedMessage ?: "账号配置操作失败", 4)
    }

    @FXML
    private fun chooseProfileRoot() {
        DirectoryChooser().apply { title = "选择登录配置目录" }.showDialog(rootPane.scene?.window)?.let {
            BattleNetAuthService.save(BattleNetAuthService.settings().copy(profileRoot = it.absolutePath))
            profileRoot.text = it.absolutePath
            refreshProfiles()
        }
    }

    private fun detectBrowserPath(browser: BrowserTypeEnum): String {
        val relativePath = browser.executablePath
        val executable = relativePath.substringAfterLast('/')
        val registryPath = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\$executable"
        for (key in listOf(WinReg.HKEY_CURRENT_USER, WinReg.HKEY_LOCAL_MACHINE)) {
            val installed = runCatching {
                Advapi32Util.registryGetStringValue(key, registryPath, "").trim().trim('"')
            }.getOrNull()
            if (!installed.isNullOrBlank() && runCatching { Files.isRegularFile(Path.of(installed)) }.getOrDefault(false)) return installed
        }
        val candidates =
            listOf("LOCALAPPDATA", "ProgramW6432", "ProgramFiles", "ProgramFiles(x86)").mapNotNull(System::getenv)
                .filter { it.isNotBlank() }.map { Path.of(it).resolve(relativePath) }
        return (candidates.firstOrNull { Files.isRegularFile(it) } ?: candidates.first()).toString()
    }

    private fun invalidateProfiles() {
        loadedProfileRoot = null
        profiles.items.clear()
        updateControls()
    }

    private fun profileDirectory(notify: Boolean = true): String? {
        val root = profileRoot.text.trim()
        val valid = root.isNotEmpty() && runCatching { Path.of(root).isAbsolute }.getOrDefault(false)
        if (!valid) {
            if (notify) {
                notificationManager.showWarn("请选择配置目录", 3)
                profileRoot.requestFocus()
            }
            return null
        }
        return root
    }

    private fun refreshProfiles(preferred: LoginProfile? = null) {
        val root = profileDirectory() ?: return
        val selection =
            preferred ?: profiles.selectionModel.selectedItem?.profile ?: BattleNetAuthService.settings().selected
        task("读取登录配置", {
            loadProfiles(root).also {
                BattleNetAuthService.save(BattleNetAuthService.settings().copy(profileRoot = root))
            }
        }) { result ->
            loadedProfileRoot = root
            profiles.items.setAll(result.toList())
            profiles.selectionModel.select(profiles.items.firstOrNull { it.profile == selection })
        }
    }

    @FXML
    private fun completeLogin() {
        val id = operationId ?: return
        task("保存登录配置", {
            finishLogin(id).also {
                if (it.status != OperationStatusEnum.READY) throw AuthException(
                    it.error ?: AuthError(AuthErrorCodeEnum.LOGIN_REQUIRED)
                )
            }
        }) { result ->
            operationId = null
            notificationManager.showSuccess("登录配置已保存", 1)
            refreshProfiles(result.profile)
        }
    }

    @FXML
    private fun cancelLogin() {
        val id = operationId ?: return
        task("取消登录", { abortLogin(id) }) {
            operationId = null
            notificationManager.showInfo("已取消登录", 2)
        }
    }

    @FXML
    private fun deleteProfile() {
        val item = profiles.selectionModel.selectedItem ?: return
        val ref = item.profile
        messageDialog(rootPane) {
            heading("删除[${item.displayName}]")
            content("该配置目录及其中的登录凭证将被移除。")
            cancelButton()
            button("删除") {
                styleError()
                onAction {
                    task("删除登录配置", { BattleNetAuthService.deleteProfile(ref) }) {
                        profiles.items.removeIf { it.profile == ref }
                        notificationManager.showSuccess("登录配置已删除", 1)
                    }
                }
            }
        }.show()
    }

    /**
     * 保存选择与立即切换共用入口；只有 switchNow 为 true 时才操作战网客户端。
     */
    private fun selectProfile(ref: LoginProfile, switchNow: Boolean = false) {
        switchingAccount = switchNow
        task(if (switchNow) "正在切换战网账号" else "保存配置选择", {
            BattleNetAuthService.chooseProfile(ref)
            if (switchNow) BattleNetAuthService.loginProfile(BattleNetAuthService.battleNetPid(), ref) else null
        }) { result ->
            notificationManager.showSuccess(
                if (!switchNow) "已保存选择" else if (result?.skipped == true) "当前已登录该账号" else "战网已登录目标账号",
                1
            )
            if (result?.skipped == false) refreshProfiles(ref)
        }
    }

    private fun storeOptions(options: BrowserOptions) {
        BattleNetAuthService.save(
            BattleNetAuthService.settings().copy(
                browser = options.browser, profileRoot = options.profileRoot
            )
        )
    }

    @FXML
    private fun clearSelection() {
        task("解除配置选择", {
            val settings = BattleNetAuthService.settings()
            BattleNetAuthService.save(settings.copy(enabled = false, selected = null))
        }) { notificationManager.showSuccess("已解除选择", 1) }
    }

    /**
     * 在单线程执行器串行运行耗时操作，将结果和控件更新送回 JavaFX 应用线程。
     * 面板关闭后仍完成进度收尾，但不再执行成功回调或显示错误。
     */
    private fun <T> task(
        title: String,
        action: () -> T,
        failure: (Throwable) -> Unit = ::report,
        success: (T) -> Unit,
    ) {
        if (busy || disposed) return
        busy = true
        val context = progressModal.show(title)
        progress = context
        updateControls()
        executor.execute {
            val result = runCatching(action)
            runUILater {
                context.finish()
                progress = null
                busy = false
                switchingAccount = false
                if (!disposed) {
                    result.fold(success, failure)
                    updateControls()
                }
            }
        }
    }

    private fun updateControls() {
        val selectedProfile = BattleNetAuthService.settings().takeIf { it.enabled }?.selected
        if (applied != selectedProfile) {
            applied = selectedProfile
            profiles.refresh()
        }
        val pending = operationId != null
        importBtn.isDisable = busy || pending
        exportBtn.isDisable = busy || pending || profiles.items.isEmpty()
        refresh.isDisable = busy || pending
        create.isDisable = busy || pending
        profiles.isDisable = busy || pending
        val selectedValid = profiles.selectionModel.selectedItem?.valid == true
        select.isDisable = busy || pending || !selectedValid || profiles.selectionModel.selectedItem?.profile == applied
        selectBtn.isDisable = select.isDisable
        reloadSession.isDisable = busy || pending || profiles.selectionModel.selectedItem == null
        rename.isDisable = reloadSession.isDisable
        delete.isDisable = reloadSession.isDisable
        switchAccount.isDisable = busy || pending || !selectedValid
        clear.isDisable = busy || pending || applied == null
        complete.isDisable = busy
        cancel.isDisable = busy
        loginActions.isVisible = pending
        loginActions.isManaged = loginActions.isVisible
        waiting.isVisible = pending
        waiting.isManaged = pending
        complete.isVisible = pending
        complete.isManaged = pending
        clear.isVisible = applied != null
    }

    /**
     * 面板显示期间订阅认证进度；异步事件切回 JavaFX 线程后再次检查订阅是否仍有效。
     */
    override fun onShown() {
        if (disposed) return
        if (subscription == null) subscription = BattleNetAuthService.subscribe { event ->
            runUILater {
                if (disposed || subscription == null) return@runUILater
                if (switchingAccount) return@runUILater
                when (event) {
                    is AuthEvent.Disconnected -> {
                        authenticationProgress?.finish()
                        authenticationProgress = null
                        report(AuthException(event.error))
                    }

                    is AuthEvent.OperationChanged -> if (event.kind == AuthEventKindEnum.LOGIN) {
                        when (event.status) {
                            OperationStatusEnum.AUTHENTICATING -> {
                                authenticationProgress?.finish()
                                authenticationProgress = progressModal.show("正在登录战网")
                            }

                            OperationStatusEnum.CALLBACK_SUBMITTED, OperationStatusEnum.FAILED, OperationStatusEnum.CANCELLED -> {
                                authenticationProgress?.finish()
                                authenticationProgress = null
                                if (event.status == OperationStatusEnum.FAILED) report(
                                    AuthException(
                                        event.error ?: AuthError(AuthErrorCodeEnum.AUTH_FAILED)
                                    )
                                )
                                else if (event.status == OperationStatusEnum.CALLBACK_SUBMITTED) notificationManager.showInfo(
                                    "认证已提交，等待战网登录",
                                    3
                                )
                            }

                            else -> Unit
                        }
                    }

                    AuthEvent.ClientAttached -> Unit
                }
            }
        }
        updateControls()
        if (!busy && operationId == null && loadedProfileRoot == null && profileDirectory(false) != null) refreshProfiles()
    }

    /**
     * 隐藏只取消界面订阅和进度展示，不取消认证任务；执行器在 close 时才关闭。
     */
    override fun onHidden() {
        subscription?.close()
        subscription = null
        authenticationProgress?.finish()
        authenticationProgress = null
    }

    override fun close() {
        disposed = true
        onHidden()
        progress?.finish()
        executor.shutdownNow()
    }

    private fun report(failure: Throwable) {
        var cause = failure
        while (cause.cause != null) cause = cause.cause!!
        log.warn(cause) { "战网登录操作失败" }
        val code = (cause as? AuthException)?.code ?: AuthErrorCodeEnum.UNKNOWN
        if (code != AuthErrorCodeEnum.SESSION_EXPIRED || !ConfigUtil.getBoolean(ConfigEnum.SEND_NOTICE)) {
            notificationManager.showError(code.message, 4)
        }
    }

    @FXML
    private fun openConfigPath() {
        val path = profileRoot.text
        if (path.isNotEmpty()) {
            SystemUtil.openFile(path)
        }
    }
}
