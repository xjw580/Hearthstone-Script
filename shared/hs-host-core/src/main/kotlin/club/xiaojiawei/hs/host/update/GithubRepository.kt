package club.xiaojiawei.hs.host.update

/**
 * Github 发布仓库。
 * @author 肖嘉威
 * @date 2024/5/23 19:19
 */
class GithubRepository(project: String) : AbstractRepository(ReleaseRepositoryEnum.GITHUB, project)
