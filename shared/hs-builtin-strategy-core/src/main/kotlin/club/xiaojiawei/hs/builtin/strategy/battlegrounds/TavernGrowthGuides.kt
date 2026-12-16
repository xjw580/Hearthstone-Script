package club.xiaojiawei.hs.builtin.strategy.battlegrounds

/**
 * 第十四赛季流派的组件与招募顺序。
 * @author 肖嘉威
 * @date 2026/11/19 20:48
 */
internal val tavernGrowthGuides = listOf(
    // 极速野猪骑士、棘刺挖掘工、健身搏猪、鲜血精研者、堑壕斗士
    GuidePlan(
        "野猪人·抉择", 88,
        requirements = listOf(listOf("BG31_323"), listOf("BG31_326", "BG33_885"), listOf("BG36_331", "BG31_320", "BG30_123")),
        core = listOf("BG31_323", "BG36_331", "BG31_326", "BG33_885", "BG34_684"),
        support = listOf("BG31_327", "BG23_017", "BG36_243"),
        cycle = listOf("BG30_123", "BG31_320", "BG36_330"),
        front = listOf("BG36_331"),
        spells = listOf("BG31_893", "BG31_892", "BG31_881", "BG20_GEM"),
        choices = listOf("BG30_123t", "BG31_320t2", "BG36_330t"),
        powers = mapOf("BG36_243" to listOf("BG36_331"))
    ),
    // 剃刀沼泽舞扇者、堑壕斗士、邪能野猪人、提图斯·瑞文戴尔、达卡莱附魔师
    GuidePlan(
        "野猪人·宝石弹幕", 72,
        requirements = listOf(listOf("BG34_682"), listOf("BG34_684", "BG28_633"), listOf("BG33_885", "BG31_326", "BG32_821")),
        core = listOf("BG34_682", "BG34_684", "BG28_633", "BG25_354", "BG26_ICC_901"),
        support = listOf("BG_LOE_077", "BG33_885", "BG32_821", "BG31_326"),
        cycle = listOf("BG30_123"),
        front = listOf("BG34_682"),
        back = listOf("BG25_354"),
        spells = listOf("BG34_689", "BG28_698", "BG20_GEM", "BG28_168"),
        carriers = listOf("BG28_633", "BG34_684"),
        choices = listOf("BG30_123t")
    ),
    // 邪能野猪人、巴琳达·斯通赫尔斯、布莱恩·铜须、空军上将罗杰斯、骄傲的私掠者
    GuidePlan(
        "野猪人·手速酒馆强化", 76,
        requirements = listOf(listOf("BG28_633"), listOf("BG33_823"), listOf("BG33_825")),
        core = listOf("BG28_633", "BG35_883", "BG_LOE_077", "BG33_823", "BG33_825"),
        support = listOf("BG36_640", "BG36_762", "BG35_155", "BG36_523", "BG36_341", "BG36_370", "BG30_121"),
        cycle = listOf("BG30_123", "BG34_682"),
        spells = listOf("BG34_689", "BG33_815", "BG20_GEM", "BG36_624", "BG33_814", "BG28_503"),
        carriers = listOf("BG36_640", "BG36_762", "BG28_633"),
        choices = listOf("BG36_341t2", "BG30_123t"),
        powers = mapOf("BG36_370" to emptyList())
    ),
    // 牺牲的愤怒卫士、提图斯·瑞文戴尔、鬼影幻术师、巴琳达·斯通赫尔斯
    GuidePlan(
        "恶魔·亡语酒馆强化", 100,
        requirements = listOf(listOf("BG36_362")),
        core = listOf("BG36_362", "BG25_354", "BG36_731", "BG35_883"),
        support = listOf("BG36_503", "BG35_155", "BG34_500"),
        front = listOf("BG36_362", "BG36_731"),
        back = listOf("BG25_354"),
        spells = listOf("BG36_880", "BG28_607"),
        carriers = listOf("BG36_731", "BG34_500", "BG36_362"),
        powers = mapOf("BG36_362" to emptyList(), "BG36_503" to emptyList()),
        condition = { view -> view.recruitTurn <= 6 || (view.minions + view.hand).any { !it.isSilenced && it.compId() in setOf("BG25_354", "BG36_731") } }
    ),
    // 恶魔干扰者、扭曲的愤怒卫士、巴琳达·斯通赫尔斯、鬼影幻术师、邪能野猪人
    GuidePlan(
        "恶魔·酒馆强化", 41,
        requirements = listOf(listOf("BG36_762"), listOf("BG35_155")),
        core = listOf("BG36_762", "BG35_155", "BG35_883", "BG36_731", "BG28_633"),
        support = listOf("BG21_004", "BG32_873", "BG30_121", "BG_LOE_077"),
        cycle = listOf("BG35_150"),
        front = listOf("BG36_731"),
        spells = listOf("BG36_880", "BG28_607", "BG36_624", "BG20_GEM", "BG28_503"),
        carriers = listOf("BG36_762", "BG21_004", "BG35_155")
    )
)
