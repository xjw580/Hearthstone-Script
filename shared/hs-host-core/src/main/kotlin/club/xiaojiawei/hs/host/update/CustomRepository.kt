package club.xiaojiawei.hs.host.update

/**
 * 提供 GitHub 兼容接口的自定义发布仓库。
 * @author 肖嘉威
 * @date 2025/12/23
 */
class CustomRepository(host: String, owner: String, project: String) :
    AbstractRepository(ReleaseRepositoryEnum.CUSTOM, project, host, owner) {
    fun latestRelease(open: ReleaseDownloader.ConnectionFactory) = latest(open)

    override fun pageUrl(tag: String, fileName: String) = downloadUrl(tag, fileName)
}
