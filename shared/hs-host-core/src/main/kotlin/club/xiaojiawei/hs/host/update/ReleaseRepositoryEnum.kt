package club.xiaojiawei.hs.host.update

import java.net.URI

/**
 * 项目的发布仓库与地址。
 * @author 肖嘉威
 * @date 2026/11/30 17:09
 */
enum class ReleaseRepositoryEnum(val label: String, val domain: String, val owner: String) {
    GITHUB("GitHub", "github.com", "xjw580"),
    GITEE("Gitee", "gitee.com", "zergqueen"),
    CUSTOM("Custom", "localhost:8080", "xiaojiawei");

    private fun repositoryUrl(project: String) = "https://$domain/$owner/$project"

    fun releaseListUrl(host: String, user: String, project: String): String =
        when (this) {
            GITHUB -> "https://api.$domain/repos/$owner/$project/releases"
            GITEE -> "https://$domain/api/v5/repos/$owner/$project/releases"
            CUSTOM -> "${customOrigin(host)}/repos/${customOwner(user)}/$project/releases"
        }

    fun releasePageUrl(tag: String, project: String): String = "${repositoryUrl(project)}/releases/tag/$tag"

    fun downloadUrl(
        tag: String,
        fileName: String,
        host: String,
        user: String,
        project: String,
    ): String {
        val base =
            if (this == CUSTOM) "${customOrigin(host)}/${customOwner(user)}/$project" else repositoryUrl(project)
        return "$base/releases/download/$tag/$fileName"
    }

    private fun customOrigin(host: String): String {
        val value = host.trim()
        val uri = runCatching { URI(if ("://" in value) value else "http://$value") }
            .getOrNull() ?: throw IllegalArgumentException("主机格式无效")
        val scheme = uri.scheme?.lowercase()
        require(
            (scheme == "http" || scheme == "https") && uri.host != null &&
                    uri.userInfo == null && uri.query == null && uri.fragment == null &&
                    (uri.path.isNullOrEmpty() || uri.path == "/") &&
                    (uri.port == -1 || uri.port in 1..65535) && !uri.rawAuthority.endsWith(":")
        ) { "主机格式无效" }
        return "$scheme://${uri.rawAuthority}"
    }

    private fun customOwner(user: String): String {
        val name = user.trim().ifEmpty { owner }
        require(name.matches(Regex("[a-zA-Z0-9_.-]+")) && name != "." && name != "..") { "用户名格式无效" }
        return name
    }
}
