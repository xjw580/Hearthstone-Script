package club.xiaojiawei.hs.auth

/**
 * 战网账号档案的身份字段规则
 * @author 肖嘉威
 * @date 2026/12/2 02:16
 */
object AccountProfileIdentity {
    const val SUPPORTED_REGION = "CN"
    private val accountIdPattern = Regex("[1-9][0-9]{0,19}")

    fun isValidAccountId(accountId: String): Boolean =
        accountIdPattern.matches(accountId) && accountId.toULongOrNull() != null
}
