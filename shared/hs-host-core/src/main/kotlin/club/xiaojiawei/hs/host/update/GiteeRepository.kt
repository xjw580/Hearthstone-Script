package club.xiaojiawei.hs.host.update

/**
 * Gitee 发布仓库。
 * @author 肖嘉威
 * @date 2024/5/23 19:20
 */
class GiteeRepository(project: String) : AbstractRepository(ReleaseRepositoryEnum.GITEE, project)
