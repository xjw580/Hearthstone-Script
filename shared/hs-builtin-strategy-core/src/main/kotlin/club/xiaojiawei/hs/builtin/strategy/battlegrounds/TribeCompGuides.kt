package club.xiaojiawei.hs.builtin.strategy.battlegrounds

/**
 * 第十四赛季流派的组件与招募顺序。
 * @author 肖嘉威
 * @date 2026/11/19 20:48
 */
internal val tribeCompGuides = listOf(
    // 蓄能女沙皇、机鳍鱼人、希望信使、坠落的飞天魔像
    GuidePlan(
        "机械·圣盾", 21,
        requirements = listOf(listOf("BG28_741"), listOf("BG28_741")),
        core = listOf("BG28_741", "BG36_764", "BG36_364", "BG35_342"),
        support = listOf("BG34_405", "BG29_611"),
        front = listOf("BG34_405", "BG29_611"),
        spells = listOf("BG28_504", "BG28_503", "BG33_817", "BG36_246"),
        carriers = listOf("BG34_405", "BG35_342")
    ),
    // 多面辅助无人机、机智的机器人、达卡莱附魔师、转运构筑机
    GuidePlan(
        "机械·扩音机", 102,
        requirements = listOf(listOf("BG26_152"), listOf("BG34_171", "BG36_366")),
        core = listOf("BG26_152", "BG36_366", "BG26_ICC_901", "BG34_171"),
        support = listOf("BG34_170", "BG36_367", "BG36_701", "BG36_851", "BG_LOE_077"),
        cycle = listOf("BG34_170"),
        front = listOf("BG34_171"),
        back = listOf("BG26_152", "BG26_ICC_901"),
        carriers = listOf("BG36_366", "BG36_367", "BG36_851", "BG26_152"),
        powers = mapOf("BG36_701" to listOf("BG34_170"))
    ),
    // 自动起床号、火花破坏机、极性B-Box拳手、空军上将罗杰斯、骄傲的私掠者
    GuidePlan(
        "机械·手速磁力", 99,
        requirements = listOf(listOf("BG36_367"), listOf("BG33_823"), listOf("BG33_825")),
        core = listOf("BG36_367", "BG36_851", "BG26_149", "BG33_823", "BG33_825"),
        support = listOf("BG36_506", "BG36_523", "BG_LOE_077"),
        cycle = listOf("BG34_170", "BG36_520", "BGS_116"),
        spells = listOf("BG33_815", "BG33_814", "BG33_813", "BG33_811", "BG33_812"),
        carriers = listOf("BG36_506", "BG36_367", "BG36_851"),
        powers = mapOf("BG36_506" to emptyList())
    ),
    // 希望信使、执念诗心龙、英勇的巢母、红衣纳迪娜
    GuidePlan(
        "龙·希望信使", 101,
        requirements = listOf(listOf("BG36_364")),
        core = listOf("BG36_364", "BG29_813", "BG36_849", "BGS_040"),
        support = listOf("BG36_241", "BGS_034", "BG24_500"),
        front = listOf("BGS_040", "BG36_849", "BG29_813", "BG36_241"),
        spells = listOf("BG36_246", "BG28_168"),
        condition = { view -> view.minions.any { it.isDivineShield || it.compId() in setOf("BG36_849", "BG36_241", "BGS_034") } && (view.recruitTurn <= 8 || (view.minions + view.hand).any { it.compId() == "BG29_813" }) }
    ),
    // 奥术守护者卡雷苟斯、布莱恩·铜须、海藻护卫、龙族看护员、英勇的巢母、执念诗心龙
    GuidePlan(
        "龙·战吼", 15,
        requirements = listOf(listOf("BGS_041"), listOf("BG_LOE_077")),
        core = listOf("BGS_041", "BG_LOE_077", "BG36_701", "BG34_633", "BG36_849", "BG29_813"),
        support = listOf("BGS_040", "BG36_242"),
        cycle = listOf("BGS_116", "BGS_123", "BG34_638t", "BG34_635t", "BG34_634t"),
        front = listOf("BGS_040", "BG36_849", "BG29_813"),
        spells = listOf("BG36_246", "BG28_168"),
        powers = mapOf("BG36_701" to listOf("BG34_633", "BGS_123", "BGS_116"))
    ),
    // 深潜巨兽、下水道老鼠头目、香蕉猛猿、猎头狮鹫
    GuidePlan(
        "野兽·深潜巨兽", 83,
        requirements = listOf(listOf("BG35_602"), listOf("BG35_604", "BG36_210")),
        core = listOf("BG35_602", "BG35_604", "BG26_802", "BG36_204"),
        support = listOf("BG36_209", "BG36_210", "BG27_084"),
        front = listOf("BG36_204", "BG35_604", "BG36_210"),
        back = listOf("BG26_802", "BG35_602"),
        spells = listOf("BG28_603"),
        carriers = listOf("BG35_604", "BG36_204"),
        choices = listOf("BG27_084t")
    ),
    // 逐亡陆行鸟、美味龙虾、猎头狮鹫、提图斯·瑞文戴尔
    GuidePlan(
        "野兽·美味龙虾", 87,
        requirements = listOf(listOf("BG36_202"), listOf("BG36_208"), listOf("BG36_204", "BG25_354")),
        core = listOf("BG36_208", "BG36_202", "BG36_204", "BG25_354"),
        support = listOf("BG36_201", "BG36_210", "BG25_016", "BG27_084"),
        cycle = listOf("BG36_206"),
        front = listOf("BG36_204", "BG36_202", "BG36_210"),
        back = listOf("BG36_208", "BG25_354"),
        spells = listOf("BG28_503"),
        carriers = listOf("BG36_202", "BG36_204"),
        choices = listOf("BG27_084t2"),
        powers = mapOf("BG36_201" to listOf("BG36_204"))
    ),
    // 巨狼戈德林、逐亡陆行鸟、提图斯·瑞文戴尔、猎头狮鹫、下水道老鼠头目、香蕉猛猿
    GuidePlan(
        "野兽·召唤", 12,
        requirements = listOf(listOf("BGS_018"), listOf("BG36_208"), listOf("BG36_204", "BG25_354")),
        core = listOf("BGS_018", "BG36_208", "BG25_354", "BG36_204", "BG35_604", "BG26_802"),
        support = listOf("BG36_201", "BG36_210"),
        cycle = listOf("BG36_206"),
        front = listOf("BG36_204", "BGS_018", "BG35_604"),
        back = listOf("BG26_802", "BG36_208", "BG25_354"),
        spells = listOf("BG28_603"),
        powers = mapOf("BG36_201" to listOf("BG36_204"))
    ),
    // 萨满招潮者、巴琳达·斯通赫尔斯、合唱鱼人、凶饿的觅食者、魔鳍真菌学家、布莱恩·铜须
    GuidePlan(
        "鱼人·招潮者", 67,
        requirements = listOf(listOf("BG36_704"), listOf("BG_LOE_077"), listOf("BG33_891", "BG35_883", "BG36_764")),
        core = listOf("BG36_704", "BG35_883", "BG26_354", "BG27_556", "BG33_891", "BG_LOE_077"),
        support = listOf("BG36_703", "BG33_318", "BG36_764"),
        front = listOf("BG26_354", "BG33_318"),
        back = listOf("BG27_556"),
        spells = listOf("BG32_337", "BG36_624", "BG20_GEM", "BG28_503"),
        carriers = listOf("BG36_703", "BG36_704", "BG33_318")
    ),
    // 黑客鱼人、下水道逃生鱼人、怒胆喷毒鱼人、海藻护卫、布莱恩·铜须
    GuidePlan(
        "鱼人·关键词", 31,
        requirements = listOf(listOf("BG36_700"), listOf("BG31_148", "BG31_149")),
        core = listOf("BG31_148", "BG36_700", "BG33_318", "BG36_701", "BG_LOE_077"),
        support = listOf("BG22_403", "BG31_149", "BG32_336"),
        cycle = listOf("BGS_020"),
        front = listOf("BG33_318", "BG31_148", "BG22_403", "BG32_336"),
        spells = listOf("BG32_337", "BG36_624"),
        carriers = listOf("BG33_318", "BG31_149"),
        powers = mapOf("BG36_700" to listOf("BG33_318", "BG31_149", "BG31_148"), "BG36_701" to listOf("BG31_148", "BGS_020", "BG32_336"))
    ),
    // 魔鳍真菌学家、小瞎眼、BG33_890t、达卡莱附魔师、布莱恩·铜须、邪火咒龙
    GuidePlan(
        "鱼人·魔鳍", 56,
        requirements = listOf(listOf("BG33_891", "BG33_890t"), listOf("BG22_403"), listOf("BG_LOE_077", "BG26_ICC_901")),
        core = listOf("BG33_891", "BG22_403", "BG33_890t", "BG26_ICC_901", "BG_LOE_077", "BG32_821"),
        support = listOf("BG33_830", "BG34_633"),
        cycle = listOf("BGS_116", "BG33_830"),
        front = listOf("BG33_890t", "BG22_403", "BG34_633"),
        spells = listOf("BG28_169", "BG31_881", "BG28_168", "BG28_504")
    ),
    // 活化艾泽里特、魔网浮灵、巴琳达·斯通赫尔斯、海藻护卫、布莱恩·铜须
    GuidePlan(
        "元素·活化艾泽里特", 95,
        requirements = listOf(listOf("BG28_707"), listOf("BG_LOE_077"), listOf("BG35_881", "BG33_823", "BG36_701")),
        core = listOf("BG28_707", "BG35_881", "BG35_883", "BG36_701", "BG_LOE_077"),
        support = listOf("BGS_126", "BG28_633", "BG33_823", "BG33_825"),
        cycle = listOf("BGS_116"),
        front = listOf("BGS_126"),
        spells = listOf("BG35_911", "BG33_815", "BG28_504", "BG28_503", "BG28_168"),
        carriers = listOf("BGS_126", "BG28_707"),
        powers = mapOf("BG36_701" to listOf("BG35_881"))
    ),
    // 无羁雷暴、空气亡魂、海藻护卫、布莱恩·铜须、酒馆旋风
    GuidePlan(
        "元素·无羁雷暴", 92,
        requirements = listOf(listOf("BG36_352"), listOf("BG_LOE_077"), listOf("BG34_858", "BG28_707")),
        core = listOf("BG36_352", "BG34_858", "BG36_701", "BG_LOE_077", "BGS_123"),
        support = listOf("BG28_707", "BG34_500"),
        cycle = listOf("BGS_115", "BGS_116"),
        spells = listOf("BG35_911", "BG28_168"),
        carriers = listOf("BG36_352"),
        powers = mapOf("BG36_701" to listOf("BGS_123", "BGS_116"))
    ),
    // 无面转化者、提图斯·瑞文戴尔、逐亡陆行鸟、猎头狮鹫
    GuidePlan(
        "畸变怪·亡语法术", 94,
        requirements = listOf(listOf("BG36_318"), listOf("BG25_354", "BG36_208", "BG33_823")),
        core = listOf("BG36_318", "BG25_354", "BG36_208", "BG36_204"),
        support = listOf("BG36_103", "BG36_101", "BG36_109", "BG36_115", "BG33_825", "BG36_201"),
        cycle = listOf("BG36_206"),
        front = listOf("BG36_204", "BG36_318"),
        back = listOf("BG36_208", "BG25_354"),
        spells = listOf("BG36_371", "BG36_301t", "BG28_504", "BG33_815"),
        powers = mapOf("BG36_201" to listOf("BG36_204"))
    ),
    // 疑之影、惧之煞、空军上将罗杰斯、骄傲的私掠者
    GuidePlan(
        "畸变怪·手速神明", 96,
        requirements = listOf(listOf("BG36_109"), listOf("BG33_823"), listOf("BG33_825")),
        core = listOf("BG36_109", "BG36_111", "BG33_823", "BG33_825"),
        support = listOf("BG36_318", "BG36_523", "BG_LOE_077", "BG36_369", "BG32_231"),
        cycle = listOf("BG36_100", "BG36_308", "BG36_520"),
        front = listOf("BG36_318"),
        back = listOf("BG36_109", "BG36_111"),
        spells = listOf("BG33_815", "BG33_814", "BG36_371", "BG28_504", "BG33_811", "BG33_812")
    ),
    // 德鲁斯特堕落屠夫、断手被遗忘者、丧钟死灵、时尚魅影、木乃伊工匠
    GuidePlan(
        "亡灵·攻击力成长", 14,
        requirements = listOf(listOf("BG32_324"), listOf("BG25_010")),
        core = listOf("BG32_324", "BG25_010", "BG36_511", "BG36_515", "BG28_309"),
        support = listOf("BG25_009", "BG36_514", "BG32_880", "BG34_690", "BG25_354"),
        front = listOf("BG28_309", "BG25_010"),
        back = listOf("BG32_324", "BG36_515", "BG36_514"),
        spells = listOf("BG28_604", "BG28_168"),
        carriers = listOf("BG34_690", "BG32_880", "BG25_010"),
        powers = mapOf("BG36_511" to listOf("BG28_309", "BG34_690", "BG25_010"))
    ),
    // 被遗忘者纺织工、时尚魅影、断手被遗忘者、空军上将罗杰斯、骄傲的私掠者
    GuidePlan(
        "亡灵·手速亡灵", 3,
        requirements = listOf(listOf("BG34_692"), listOf("BG33_823"), listOf("BG33_825")),
        core = listOf("BG34_692", "BG36_515", "BG25_010", "BG33_823", "BG33_825"),
        support = listOf("BG36_523", "BG_LOE_077", "BG32_340"),
        cycle = listOf("BGS_116", "BG36_520", "BG32_340"),
        front = listOf("BG25_010"),
        back = listOf("BG36_515"),
        spells = listOf("BG33_815", "BG33_814", "BG28_604", "BG33_812", "BG33_811", "BG28_504"),
        carriers = listOf("BG25_010")
    )
)
