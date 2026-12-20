package club.xiaojiawei.hs.app.auth

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinReg

/**
 * 炉石直启账号令牌服务
 * @author 肖嘉威
 * @date 2026/12/21 00:10
 */
internal object DirectGameLoginService {
    private const val LAUNCH_OPTIONS_KEY =
        "Software\\Blizzard Entertainment\\Battle.net\\Launch Options\\WTCG"
    private const val WEB_TOKEN = "WEB_TOKEN"
    private val entropy = byteArrayOf(
        0xC8.toByte(), 0x76, 0xF4.toByte(), 0xAE.toByte(),
        0x4C, 0x95.toByte(), 0x2E, 0xFE.toByte(),
        0xF2.toByte(), 0xFA.toByte(), 0x0F, 0x54,
        0x19, 0xC0.toByte(), 0x9C.toByte(), 0x43,
    )

    /**
     * 有选中配置时换取并写入一次性登录令牌。
     *
     * @return 是否写入了令牌。
     */
    fun prepareSelectedProfile(): Boolean {
        val settings = BattleNetAuthService.settings()
        val profile = settings.takeIf { it.enabled }?.selected ?: return false
        val metadata = BattleNetAuthService.readProfile(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason ?: AuthErrorCodeEnum.SESSION_REQUIRED)
        val session = AuthSessionStore().load(profile, metadata)
        val token = AuthHttpFlow(session).exchangeGameLoginToken()
        var protectedToken: ByteArray? = null
        try {
            protectedToken = Crypt32Util.cryptProtectData(token, entropy, 0, null, null)
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, LAUNCH_OPTIONS_KEY)
            Advapi32Util.registrySetBinaryValue(
                WinReg.HKEY_CURRENT_USER,
                LAUNCH_OPTIONS_KEY,
                WEB_TOKEN,
                protectedToken,
            )
            return true
        } finally {
            token.fill(0)
            protectedToken?.fill(0)
        }
    }

    fun clearWebToken() {
        if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, LAUNCH_OPTIONS_KEY, WEB_TOKEN)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, LAUNCH_OPTIONS_KEY, WEB_TOKEN)
        }
    }
}
