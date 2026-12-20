package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.auth.DirectGameLoginService
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.LAUNCH_PROGRAM_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.common.util.isFalse
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser.*
import java.nio.file.Path
import java.util.concurrent.TimeUnit


/**
 * 启动游戏
 * @author 肖嘉威
 * @date 2023/7/5 14:38
 */
class GameStarter : AbstractStarter() {

    override fun execStart(task: StarterTask) {
        log.info { "开始检查${GAME_CN_NAME}" }
        val gameHWND = ScriptStatus.gameHWND
        if (gameHWND != null && User32.INSTANCE.IsWindow(gameHWND)) {
            next(gameHWND, task)
            return
        }
        val startWithoutBattleNet = ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean()
        val webTokenWritten = startWithoutBattleNet && launchWithoutBattleNet()
        var startTime = System.currentTimeMillis()
        var firstLogLaunch = true
        var firstLogSecondaryLaunch = true
        task.schedule {
            LAUNCH_PROGRAM_THREAD_POOL.scheduleWithFixedDelay(
                task.execution.runnable {
                    do {
                        if (startTime == -1L) break
                        val diffTime = System.currentTimeMillis() - startTime
                        if (diffTime > 30_000) {
                            if (startWithoutBattleNet) {
                                if (webTokenWritten) DirectGameLoginService.clearWebToken()
                                throw IllegalStateException("无战网启动失败，请通过战网检查并更新游戏")
                            }
                            log.warn { "启动${GAME_CN_NAME}失败次数过多，重新执行启动器链" }
                            startTime = -1L
                            task.schedule {
                                EXTRA_THREAD_POOL.schedule(task.execution.runnable {
                                    GameUtil.killGame(true)
                                    if (task.execution.isCurrent()) GameUtil.killLoginPlatform()
                                    if (task.execution.isCurrent()) GameUtil.killPlatform()
                                    task.restart()
                                }, 1, TimeUnit.SECONDS)
                            }
                            break
                        }
                        if (GameUtil.isAliveOfGame()) {
//                    游戏刚启动时可能找不到窗口句柄
                            GameUtil.findGameHWND()?.let {
                                next(it, task)
                            } ?: let {
                                if (diffTime > 10_000) {
                                    log.info { "${GAME_CN_NAME}已在运行，但未找到对应窗口句柄" }
                                }
                            }
                        } else {
                            if (startWithoutBattleNet) {
                                Thread.sleep(500)
                                break
                            }
                            if (diffTime > 10_000) {
                                val startupModeEnum = ConfigExUtil.getGameStartupMode().last()
                                if (firstLogSecondaryLaunch) {
                                    firstLogSecondaryLaunch = false
                                    log.info { "以${startupModeEnum.name}方式启动${GAME_CN_NAME}" }
                                }
                                startupModeEnum.exec()
                            } else {
                                val startupModeEnum = ConfigExUtil.getGameStartupMode().first()
                                if (firstLogLaunch) {
                                    firstLogLaunch = false
                                    log.info { "以${startupModeEnum.name}方式启动${GAME_CN_NAME}" }
                                }
                                startupModeEnum.exec()
                            }
                            Thread.sleep(500)
                        }
                    } while (false)
                },
                100,
                500,
                TimeUnit.MILLISECONDS,
            )
        }
    }


    private fun next(gameHWND: HWND, task: StarterTask) {
        if (!task.execution.isCurrent()) return
        updateGameMsg(gameHWND, task)
        go {
            if (!task.execution.isCurrent()) return@go
            if (ConfigEnum.PREVENT_ADMIN_LAUNCH_GAME.getBoolean() && GameUtil.getGameProgramPermission()
                    .isAdministration()
            ) {
                log.warn { "${GAME_CN_NAME}正在以管理员权限运行" }
            } else {
                log.info { GAME_CN_NAME + "正在运行" }
            }
            if (!task.execution.isCurrent()) return@go
            if (!ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean() &&
                ConfigEnum.CLOSE_PLATFORM_AFTER_START_GAME.getBoolean()
            ) {
                GameUtil.killPlatform()
            } else if (!ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean() &&
                ConfigEnum.BOTTOM_PLACEMENT_PLATFORM_AFTER_START_GAME.getBoolean()
            ) {
//        将战网窗口置底
                User32ExDll.INSTANCE.SetWindowPos(
                    ScriptStatus.platformHWND,
                    User32ExDll.HWND_BOTTOM,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOACTIVATE xor SWP_NOMOVE xor SWP_NOSIZE
                )
            }
        }


        task.next()
    }

    private fun launchWithoutBattleNet(): Boolean {
        val gamePath = Path.of(ConfigEnum.GAME_PATH.getString(), GAME_PROGRAM_NAME)
        check(gamePath.toFile().isFile) { "未找到${GAME_CN_NAME}程序，请先通过战网安装或更新游戏" }
        val webTokenWritten = try {
            DirectGameLoginService.prepareSelectedProfile()
        } catch (error: Exception) {
            throw IllegalStateException("使用选中的账号配置生成登录令牌失败", error)
        }
        try {
            val arguments = listOf("-launch", "-uid", "hs_beta")
            if (ConfigEnum.PREVENT_ADMIN_LAUNCH_GAME.getBoolean()) {
                check(CSystemDll.launchAsNormalUser(gamePath.toString(), arguments)) {
                    "无法以普通用户权限启动${GAME_CN_NAME}"
                }
            } else {
                CMDUtil.directExec(gamePath.toString(), *arguments.toTypedArray())
            }
        } catch (error: Exception) {
            if (webTokenWritten) runCatching { DirectGameLoginService.clearWebToken() }.onFailure(error::addSuppressed)
            throw IllegalStateException("无战网启动失败，请通过战网检查并更新游戏", error)
        }
        return webTokenWritten
    }

    private fun updateGameMsg(gameHWND: HWND, task: StarterTask) {
        ScriptStatus.gameHWND = gameHWND
        ScriptStatus.platformHWND = GameUtil.findPlatformHWND()
        GameUtil.updateGameRect()
        go {
            Thread.sleep(3000)
            if (!task.execution.isCurrent()) return@go
            GameUtil.updateGameRect()
            ConfigUtil.getBoolean(ConfigEnum.UPDATE_GAME_WINDOW).isFalse {
                CSystemDll.INSTANCE.limitWindowResize(gameHWND, true)
            }
        }
    }
}
