package club.xiaojiawei.hs.generator

/**
 * 卡牌描述的词元切分，保留原文位置
 * @author 肖嘉威
 * @date 2026/11/5 23:02
 */
internal object CardTextLexer {
    private val words = buildMap<String, TokenKindEnum> {
        fun words(kind: TokenKindEnum, vararg values: String) = values.forEach { put(it, kind) }
        words(TokenKindEnum.BATTLECRY, "战吼")
        words(TokenKindEnum.COMBO, "连击")
        words(TokenKindEnum.OUTCAST, "流放")
        words(TokenKindEnum.FINALE, "压轴")
        words(TokenKindEnum.DORMANT, "休眠")
        words(TokenKindEnum.AWAKEN, "唤醒")
        words(TokenKindEnum.OVERHEAL, "过量治疗")
        words(TokenKindEnum.OVERHEALED, "被过量治疗", "受到过量治疗")
        words(TokenKindEnum.INSPIRE, "激励")
        words(TokenKindEnum.SPELLBURST, "法术迸发")
        words(TokenKindEnum.COMBAT_START, "战斗开始时")
        words(TokenKindEnum.FRENZY, "暴怒")
        words(TokenKindEnum.AVENGE, "复仇")
        words(TokenKindEnum.DEATHRATTLE, "亡语")
        words(TokenKindEnum.TRIGGER, "触发")
        words(TokenKindEnum.RALLY, "进击")
        words(TokenKindEnum.HERO_POWER, "英雄技能")
        words(TokenKindEnum.KEYWORD, "抽到时施放")
        words(TokenKindEnum.TRADEABLE, "可交易")
        words(TokenKindEnum.CORRUPTED, "已腐蚀")
        words(TokenKindEnum.CORRUPT, "腐蚀")
        words(TokenKindEnum.TRADE, "交易")
        words(TokenKindEnum.THIS_CARD, "此牌")
        words(TokenKindEnum.REFERRED_CARD, "该牌")
        words(TokenKindEnum.REDUCE, "减少")
        words(TokenKindEnum.INCREASE, "增加")
        words(TokenKindEnum.LOSE, "失去")
        words(TokenKindEnum.KEEP_DURABILITY, "不会失去耐久度", "不会消耗耐久度")
        words(TokenKindEnum.THIS_WEAPON, "这把武器", "本武器")
        words(TokenKindEnum.BASIC, "基础")
        words(TokenKindEnum.COMPANION, "动物伙伴", "伙伴")
        words(TokenKindEnum.SEED, "魔种", "灵种")
        words(TokenKindEnum.LACKEY, "跟班")
        words(TokenKindEnum.GOLDEN, "金色")
        words(TokenKindEnum.DESIRED, "你想要的")
        words(TokenKindEnum.EXCEPT, "除了", "除")
        words(TokenKindEnum.UNLESS, "除非")
        words(TokenKindEnum.OTHERWISE, "否则")
        words(TokenKindEnum.BESIDES, "之外", "外")
        words(TokenKindEnum.WILL, "会", "还会")
        words(
            TokenKindEnum.KEYWORD,
            "嘲讽",
            "圣盾",
            "坚韧",
            "潜行",
            "冲锋",
            "突袭",
            "超级风怒",
            "风怒",
            "剧毒",
            "烈毒",
            "吸血",
            "磁力",
            "复生",
            "扰魔",
            "免疫"
        )
        words(TokenKindEnum.KEYWORD, "已锻造", "已注能", "回响", "双生法术")
        words(TokenKindEnum.SPELL_POWER, "法术伤害")
        words(TokenKindEnum.OVERLOAD, "过载")
        words(TokenKindEnum.DAMAGE, "造成")
        words(TokenKindEnum.INSTEAD, "改为")
        words(TokenKindEnum.HURT, "受到")
        words(TokenKindEnum.DAMAGE_UNIT, "伤害")
        words(TokenKindEnum.FATIGUE_DAMAGE, "疲劳伤害")
        words(TokenKindEnum.SAME_AMOUNT, "等量", "相同数量")
        words(TokenKindEnum.KEEP, "保留")
        words(TokenKindEnum.SPEND, "消耗")
        words(TokenKindEnum.IN_ORDER_TO, "以", "来")
        words(TokenKindEnum.REPLACE, "替换")
        words(TokenKindEnum.SPENT, "所消耗")
        words(TokenKindEnum.GAINED_EARLIER, "获得过")
        words(TokenKindEnum.CHANGED, "发生变化")
        words(TokenKindEnum.CONVERT_REMAINDER, "将其余部分转化为")
        words(TokenKindEnum.CONVERT_TO, "转化为")
        words(TokenKindEnum.HEAL, "恢复")
        words(TokenKindEnum.HEALED, "获得治疗", "受到治疗")
        words(TokenKindEnum.DRAW, "抽取", "抽到", "抽")
        words(TokenKindEnum.DISCARD, "弃掉", "弃")
        words(TokenKindEnum.IF_DISCARD_SELF, "如果你弃掉本牌")
        words(TokenKindEnum.UNSPECIFIED_COUNT, "若干数量")
        words(TokenKindEnum.COUNT, "数量")
        words(TokenKindEnum.CAST, "施放", "释放")
        words(TokenKindEnum.PLAY, "使用", "打出")
        words(TokenKindEnum.SELL, "出售")
        words(TokenKindEnum.BUY, "购买")
        words(TokenKindEnum.SPELL, "法术")
        words(TokenKindEnum.SPELLCRAFT, "塑造法术")
        words(TokenKindEnum.SECRET, "奥秘")
        words(TokenKindEnum.REVEALED, "被揭示")
        words(TokenKindEnum.SCHOOL, "奥术", "火焰", "冰霜", "自然", "神圣", "暗影", "邪能")
        constructedClassIds.keys.forEach { put(it, TokenKindEnum.CARD_CLASS) }
        words(TokenKindEnum.WEAPON, "武器")
        words(TokenKindEnum.HAS_WEAPON, "你装备着武器")
        words(TokenKindEnum.EQUIP, "装备")
        words(TokenKindEnum.FROM, "从")
        words(TokenKindEnum.ATTACK_ACTION, "攻击", "进攻")
        words(
            TokenKindEnum.CLEAVE, "同时对其攻击目标相邻的随从造成伤害", "同时对其攻击目标的相邻随从造成伤害",
            "同时对攻击目标相邻的随从造成伤害"
        )
        words(TokenKindEnum.GAIN, "获得", "获取")
        words(TokenKindEnum.PERMANENT_GAIN, "永久获得")
        words(TokenKindEnum.RECRUIT, "招募")
        words(TokenKindEnum.POSSESS, "拥有")
        words(TokenKindEnum.SUMMON, "召唤")
        words(TokenKindEnum.COPY, "复制")
        words(TokenKindEnum.LAST_TAVERN_SPELL, "你施放的上一个酒馆法术")
        words(TokenKindEnum.TRANSFORM, "变形成为", "变形成")
        words(TokenKindEnum.SET_TO, "变为")
        words(TokenKindEnum.SWAP_STATS, "互换", "交换")
        words(TokenKindEnum.DOUBLE_STAT, "翻倍", "双倍")
        words(TokenKindEnum.RETURN_TO_HAND, "移回")
        words(TokenKindEnum.ADD_TO_HAND, "置入", "加入")
        words(TokenKindEnum.SHUFFLE_INTO, "洗入")
        words(TokenKindEnum.UNSPENT_GOLD, "未花费的铸币")
        words(TokenKindEnum.CARD_OWNER, "拥有者")
        words(TokenKindEnum.HAVE, "具有", "有")
        words(TokenKindEnum.EQUAL_TO, "等同于")
        words(TokenKindEnum.SAME_COST, "法力值消耗相同")
        words(TokenKindEnum.SELF_COST, "法力值消耗与本随从相同")
        words(TokenKindEnum.MAX_HEALTH, "生命值上限")
        words(TokenKindEnum.DISTRIBUTE, "分配到")
        words(TokenKindEnum.RANGE_END, "到")
        words(TokenKindEnum.ON, "身上", "上")
        words(TokenKindEnum.REPEAT, "重复")
        words(TokenKindEnum.THIS_EFFECT, "此效果")
        words(TokenKindEnum.UNTIL, "直到")
        words(TokenKindEnum.UNTIL_NEXT_TURN, "直到下个回合", "直到下一个回合", "直到下回合")
        words(TokenKindEnum.NEXT_TURN, "在下回合", "下回合", "下个回合")
        words(TokenKindEnum.ANY_ONE, "某个")
        words(TokenKindEnum.TIMES, "次")
        words(TokenKindEnum.CHOOSE, "抉择")
        words(TokenKindEnum.OR, "或者", "或")
        words(TokenKindEnum.SELECT, "选择")
        words(TokenKindEnum.DISCOVER, "发现")
        words(TokenKindEnum.NO_MINION_RACE, "没有类型")
        words(TokenKindEnum.CURRENT_TAVERN_TIER, "你当前等级")
        words(TokenKindEnum.WARBAND, "你的战队中")
        words(TokenKindEnum.DIFFERENT, "不同的")
        words(TokenKindEnum.BONUS_KEYWORD, "额外关键词")
        words(TokenKindEnum.TAVERN_SPELL, "酒馆法术")
        words(TokenKindEnum.LEFTMOST, "最左边")
        words(TokenKindEnum.RIGHTMOST, "最右边")
        words(TokenKindEnum.MINION_STATS, "属性值")
        words(TokenKindEnum.TAVERN_TIER, "等级")
        words(TokenKindEnum.EVEN_TAVERN_TIER, "偶数等级")
        words(TokenKindEnum.ARMOR, "护甲值", "护甲")
        words(TokenKindEnum.HEALTH, "生命值", "生命")
        words(TokenKindEnum.DURABILITY, "耐久度")
        words(TokenKindEnum.ATTACK, "攻击力")
        words(TokenKindEnum.COST, "法力值消耗")
        words(TokenKindEnum.LESS, "小于")
        words(TokenKindEnum.AT_MOST, "小于或等于", "最多", "或更低")
        words(TokenKindEnum.GREATER, "大于")
        words(TokenKindEnum.AT_LEAST, "大于或等于")
        words(TokenKindEnum.EQUAL, "等于")
        words(TokenKindEnum.DESTROY, "消灭", "摧毁")
        words(TokenKindEnum.TAKE_CONTROL, "夺取")
        words(TokenKindEnum.GIVE_TO, "交给")
        words(TokenKindEnum.CONTROL, "控制权")
        words(TokenKindEnum.CONTROLS, "控制着", "控制")
        words(TokenKindEnum.NO_CONTROL, "没有控制")
        words(TokenKindEnum.ANY, "任何")
        words(TokenKindEnum.SILENCE, "沉默")
        words(TokenKindEnum.FREEZE, "冻结")
        words(TokenKindEnum.FROZEN_QUALIFIER, "被", "已被", "未被", "没有被")
        words(TokenKindEnum.MANA, "法力水晶")
        words(TokenKindEnum.MANA_POINTS, "法力值")
        words(TokenKindEnum.GOLD, "枚铸币")
        words(TokenKindEnum.RAISE_GOLD_CAP, "铸币上限提高")
        words(TokenKindEnum.MEASURE, "枚")
        words(TokenKindEnum.EMPTY, "空")
        words(TokenKindEnum.FREE, "免费的", "免费")
        words(TokenKindEnum.REFRESH, "复原")
        words(TokenKindEnum.TAVERN_REFRESH, "刷新")
        words(TokenKindEnum.TAVERN, "酒馆")
        words(TokenKindEnum.GOLD_COST, "消耗的铸币")
        words(TokenKindEnum.STEAL_FROM_TAVERN, "偷取酒馆中的", "偷取酒馆中")
        words(TokenKindEnum.ADD_TO_TAVERN, "在酒馆中添加")
        words(TokenKindEnum.ORIGINAL_TAVERN_TIER, "原有等级")
        words(TokenKindEnum.SELECTED_MINION_TYPE, "所选类型")
        words(TokenKindEnum.SAME_MINION_TYPE, "与其同类型的")
        words(TokenKindEnum.IN_TAVERN, "酒馆中")
        words(TokenKindEnum.CONSUME, "吞食")
        words(TokenKindEnum.SELECTED_MINION, "选中随从")
        words(TokenKindEnum.TEMPORARY_MANA, "仅限本回合可用", "临时")
        words(TokenKindEnum.CANT_ATTACK, "无法攻击", "无法进行攻击")
        words(TokenKindEnum.PREPOSITION, "对", "为")
        words(TokenKindEnum.MAKE, "使", "将")
        words(TokenKindEnum.FRIENDLY, "你的", "友方", "己方")
        words(TokenKindEnum.ENEMY, "敌方", "对手的")
        words(TokenKindEnum.YOU, "你")
        words(TokenKindEnum.OPPONENT, "你的对手", "对手", "对方")
        words(TokenKindEnum.SELF, "本随从", "该随从", "自身")
        words(TokenKindEnum.SOURCE_CHARACTER, "本角色")
        words(TokenKindEnum.REFERENCE, "该目标", "目标", "其", "它", "该角色")
        words(TokenKindEnum.LEGENDARY, "传说")
        words(TokenKindEnum.AFFORDABLE, "你有足够的法力值使用的")
        words(TokenKindEnum.MINION, "随从")
        words(TokenKindEnum.LOCATION, "地标")
        words(TokenKindEnum.RACE, *minionRaces.keys.toTypedArray())
        words(TokenKindEnum.NON, "非")
        words(TokenKindEnum.ALL_MINION_TYPES, "全部随从类型")
        words(TokenKindEnum.CHARACTER, "角色")
        words(TokenKindEnum.ENEMIES, "敌人")
        words(TokenKindEnum.HERO, "英雄")
        words(TokenKindEnum.HAND, "手牌")
        words(TokenKindEnum.DECK, "牌库")
        words(TokenKindEnum.BOARD, "战场", "场")
        words(TokenKindEnum.IN, "中", "里", "上")
        words(TokenKindEnum.ALL, "所有", "双方", "全部")
        words(TokenKindEnum.OTHER, "其他", "另一个", "另一职业", "任意职业")
        words(TokenKindEnum.ADJACENT, "相邻")
        words(TokenKindEnum.INCLUDE_ADJACENT, "及其相邻的随从", "及其相邻随从", "和其相邻的随从")
        words(TokenKindEnum.GROUP_REFERENCE, "它们", "其中")
        words(TokenKindEnum.RANDOM_TARGETS, "目标随机而定")
        words(TokenKindEnum.RANDOM, "随机")
        words(TokenKindEnum.DAMAGED, "受伤的", "受伤", "仍处于受伤状态", "处于受伤状态")
        words(TokenKindEnum.ENRAGE, "激怒")
        words(TokenKindEnum.UNDAMAGED, "未受伤的", "未受伤")
        words(TokenKindEnum.CARD, "卡牌", "牌")
        words(TokenKindEnum.MEASURE, "个", "名", "张", "点", "位", "只", "条", "根", "把", "匹")
        words(TokenKindEnum.OF, "的")
        words(TokenKindEnum.JOIN, "并且", "然后", "并", "和", "与", "以及", "再", "便", "则", "就")
        words(TokenKindEnum.TEMPORARY, "在本回合中", "在本回合", "本回合", "在本回合内", "在当回合")
        words(TokenKindEnum.AT, "在")
        words(TokenKindEnum.WHEN_EVENT, "当")
        words(TokenKindEnum.EVERY, "每当", "每个", "每")
        words(TokenKindEnum.EACH, "各")
        words(TokenKindEnum.BOTH_PLAYERS, "双方玩家", "每个玩家")
        words(TokenKindEnum.TURN, "回合")
        words(TokenKindEnum.START, "开始")
        words(TokenKindEnum.END, "结束")
        words(TokenKindEnum.WHEN, "时", "后")
        words(TokenKindEnum.IF, "如果", "若")
        words(TokenKindEnum.IS, "是")
        words(TokenKindEnum.BLOOD_GEM_BONUS, "该宝石还能使野猪人获得")
        words(TokenKindEnum.IMPROVE_DEEP_BLUES, "提升你此后的深沉蓝调效果")
        words(TokenKindEnum.GRANTS_MINION_STATS, "能使随从获得属性值的")
        words(TokenKindEnum.BLOOD_GEM, "鲜血宝石")
        words(TokenKindEnum.USED_ON, "用于")
        words(TokenKindEnum.THIS_GAME, "在本局对战中")
        words(TokenKindEnum.EXTRA, "额外")
        words(TokenKindEnum.COST_RANK, "最低", "最高")
        words(TokenKindEnum.AT_LEAST, "至少")
        words(TokenKindEnum.OR_MORE, "或者更多", "或更多")
        words(TokenKindEnum.ANY, "任何")
        words(TokenKindEnum.NONE, "没有")
        words(TokenKindEnum.CURRENT_TURN_IS, "此时是")
        words(TokenKindEnum.ALIVE, "依然存活", "仍然存活", "存活下来", "存活")
        words(TokenKindEnum.DEAD, "死亡")
    }.entries.sortedByDescending { it.key.length }
    private val punctuation = mapOf(
        '@' to TokenKindEnum.ALTERNATIVE,
        '“' to TokenKindEnum.OPEN_QUOTE, '”' to TokenKindEnum.CLOSE_QUOTE,
        '。' to TokenKindEnum.PERIOD, '.' to TokenKindEnum.PERIOD,
        '，' to TokenKindEnum.COMMA, ',' to TokenKindEnum.COMMA,
        '：' to TokenKindEnum.COLON, ':' to TokenKindEnum.COLON,
        '；' to TokenKindEnum.SEMICOLON, ';' to TokenKindEnum.SEMICOLON,
        '+' to TokenKindEnum.PLUS, '-' to TokenKindEnum.MINUS, '/' to TokenKindEnum.SLASH,
        '（' to TokenKindEnum.OPEN_PAREN, '(' to TokenKindEnum.OPEN_PAREN,
        '）' to TokenKindEnum.CLOSE_PAREN, ')' to TokenKindEnum.CLOSE_PAREN,
    )
    private val digits = "零一二三四五六七八九"

    fun tokenize(text: String): List<CardToken> = buildList {
        var position = 0
        while (position < text.length) {
            val start = position
            if (text[position].isWhitespace() || text[position] == '&' && !text.startsWith("&nbsp;", position) && lastOrNull()?.kind in setOf(
                    TokenKindEnum.COLON,
                    TokenKindEnum.COMMA,
                    TokenKindEnum.PERIOD
                )
            ) {
                position++
                continue
            }
            val markup =
                listOf("<b>", "</b>", "<i>", "</i>", "[x]", "&nbsp;").firstOrNull { text.startsWith(it, position) }
            if (markup != null) {
                position += markup.length
                continue
            }
            punctuation[text[position]]?.let { kind ->
                add(CardToken(kind, text[position].toString(), position))
                position++
            }
            if (position != start) continue
            if (text[position] == '{' && position + 2 < text.length && text[position + 1] in '0'..'5' && text[position + 2] == '}') {
                add(CardToken(TokenKindEnum.STATS_PLACEHOLDER, text.substring(position, position + 3), position))
                position += 3
                continue
            }
            var numberStart = position
            if (text[numberStart] in "$#") {
                numberStart++
                if (numberStart < text.length && text[numberStart] in "ad") numberStart++
            }
            if (numberStart < text.length && text[numberStart].isDigit()) {
                position = numberStart
                while (position < text.length && text[position].isDigit()) position++
                val raw = text.substring(numberStart, position)
                add(CardToken(TokenKindEnum.NUMBER, text.substring(start, position), start, raw.toIntOrNull()))
                continue
            }
            if (text[position] in digits || text[position] in "十两") {
                while (position < text.length && (text[position] in digits || text[position] in "十两")) position++
                val raw = text.substring(start, position)
                val value = when {
                    raw == "两" -> 2
                    raw.length == 1 && raw != "十" -> digits.indexOf(raw[0])
                    raw == "十" -> 10
                    raw.count { it == '十' } == 1 -> {
                        val parts = raw.split('十')
                        val tens = if (parts[0].isEmpty()) 1 else digits.indexOf(parts[0].singleOrNull() ?: '?')
                        val units = if (parts[1].isEmpty()) 0 else digits.indexOf(parts[1].singleOrNull() ?: '?')
                        if (tens in 1..9 && units in 0..9) tens * 10 + units else null
                    }

                    else -> null
                }
                add(CardToken(TokenKindEnum.NUMBER, raw, start, value))
                continue
            }
            var wordEnd = position
            val word = words.firstOrNull { candidate ->
                var cursor = position
                for (character in candidate.key) {
                    while (cursor < text.length && text[cursor].isWhitespace()) cursor++
                    if (text.getOrNull(cursor) != character) return@firstOrNull false
                    cursor++
                }
                wordEnd = cursor
                true
            }
            if (word != null) {
                add(CardToken(word.value, word.key, position))
                position = wordEnd
            } else {
                add(CardToken(TokenKindEnum.UNKNOWN, text[position].toString(), position))
                position++
            }
        }
        add(CardToken(TokenKindEnum.EOF, "", text.length))
    }
}

internal enum class TokenKindEnum {
    CORRUPTED, CORRUPT,
    LOSE, THIS_WEAPON,
    BLOOD_GEM, IMPROVE_DEEP_BLUES, GRANTS_MINION_STATS, THIS_GAME, EXTRA, USED_ON,
    IN_TAVERN, SELECTED_MINION, ADD_TO_TAVERN, SAME_MINION_TYPE, ORIGINAL_TAVERN_TIER, SELECTED_MINION_TYPE,
    WARBAND, DIFFERENT, BONUS_KEYWORD,
    UNTIL_NEXT_TURN, NEXT_TURN,
    SPELLCRAFT,
    INCREASE,
    UNSPENT_GOLD,
    LAST_TAVERN_SPELL,
    LACKEY,
    LEFTMOST, RIGHTMOST,
    NO_MINION_RACE,
    DISCARD, IF_DISCARD_SELF,
    RAISE_GOLD_CAP, COMBAT_START,
    GOLDEN, AVENGE,
    DORMANT, SEED, AWAKEN, OVERHEAL, OVERHEALED, INSPIRE, CLEAVE, SPELLBURST, FRENZY, SAME_AMOUNT, KEEP, CONVERT_REMAINDER, CONVERT_TO, SPEND, SPENT, IN_ORDER_TO, REPLACE, GAINED_EARLIER, CHANGED,
    TRIGGER, INCLUDE_ADJACENT, GROUP_REFERENCE,
    NON, HAS_WEAPON, EQUIP, INSTEAD,
    TRADEABLE, TRADE, THIS_CARD, REFERRED_CARD, REDUCE, BASIC, COMPANION, DESIRED, EXCEPT, BESIDES, UNLESS, OTHERWISE, WILL, ALTERNATIVE, STATS_PLACEHOLDER, SET_TO, SWAP_STATS, DOUBLE_STAT, UNDAMAGED, BOTH_PLAYERS,
    LEGENDARY, AFFORDABLE, KEEP_DURABILITY,
    NUMBER, UNSPECIFIED_COUNT, COUNT, BATTLECRY, COMBO, OUTCAST, FINALE, DEATHRATTLE, HERO_POWER, OVERLOAD, KEYWORD, SPELL_POWER, DAMAGE, HURT, DAMAGE_UNIT,
    FATIGUE_DAMAGE, CAST, PLAY, SELL, BUY, SPELL, SCHOOL, CARD_CLASS, WEAPON, FROM, ATTACK_ACTION, EQUAL_TO, MAX_HEALTH, DISTRIBUTE, ON, REPEAT, THIS_EFFECT, UNTIL, ANY_ONE, TIMES,
    HEAL, HEALED, DRAW, GAIN, PERMANENT_GAIN, POSSESS, SUMMON, RECRUIT, COPY, TRANSFORM, RETURN_TO_HAND, ADD_TO_HAND, SHUFFLE_INTO, CARD_OWNER, HAVE, CHOOSE, OR, SELECT, DISCOVER,
    ARMOR, HEALTH, DURABILITY, ATTACK, DESTROY, TAKE_CONTROL, GIVE_TO, CONTROL, SILENCE, FREEZE, FROZEN_QUALIFIER, MANA, MANA_POINTS, CANT_ATTACK,
    COST, COST_RANK, SAME_COST, SELF_COST, LESS, AT_MOST, GREATER, AT_LEAST, EQUAL,
    PREPOSITION, MAKE, FRIENDLY, ENEMY, YOU, OPPONENT, SELF, SOURCE_CHARACTER, REFERENCE, MINION, RACE, ALL_MINION_TYPES, CHARACTER, SECRET, REVEALED,
    ENEMIES, HERO, HAND, DECK, BOARD, IN, ALL, OTHER, ADJACENT, RANDOM, RANDOM_TARGETS, DAMAGED, ENRAGE, CARD, MEASURE, OF, JOIN, TEMPORARY,
    AT, EVERY, TURN, START, END, WHEN, IF, IS, CURRENT_TURN_IS, ALIVE, DEAD, CONTROLS, NO_CONTROL, ANY, BLOOD_GEM_BONUS,
    OPEN_QUOTE, CLOSE_QUOTE, PERIOD, COMMA, COLON, SEMICOLON, PLUS, MINUS, SLASH, OPEN_PAREN, CLOSE_PAREN, UNKNOWN, EOF,
    EMPTY, FREE, TAVERN_REFRESH, TAVERN, GOLD_COST, STEAL_FROM_TAVERN, CONSUME, REFRESH, TEMPORARY_MANA, GOLD, TAVERN_TIER, EVEN_TAVERN_TIER, CURRENT_TAVERN_TIER, TAVERN_SPELL, MINION_STATS, LOCATION, WHEN_EVENT, OR_MORE, NONE, EACH, RANGE_END,
    RALLY,
}

internal data class CardToken(val kind: TokenKindEnum, val text: String, val offset: Int, val number: Int? = null)
