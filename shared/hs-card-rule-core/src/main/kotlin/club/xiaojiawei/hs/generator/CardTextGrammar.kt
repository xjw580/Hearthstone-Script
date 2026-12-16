package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.DrawCostRankEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.RandomSpellFilter
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.WeaponDestructionRewardEnum
import club.xiaojiawei.hs.generator.TokenKindEnum.*
import kotlin.math.abs

/**
 * 卡牌能力、目标和效果的递归下降语法解析
 * @author 肖嘉威
 * @date 2026/11/5 23:02
 */
internal class CardTextGrammar(
    private val tokens: List<CardToken>, private val type: String?, private val battlegrounds: Boolean = false,
) {
    private var position = 0
    private var previous: TargetSyntax? = null
    private var previousMinion: TargetSyntax? = null
    private var selection: TargetSyntax? = null
    private var castsWhenDrawn = false
    private var abilityKind = ""
    private var abilityEvent: String? = null
    private var friendlyHeroDamageBody = -1
    private var tradedMinion: TargetTypeEnum? = null
    private var triggerRace: CardRaceEnum? = null
    private var choiceImplicitTarget: TargetSyntax? = null
    private var explicitSelection: TargetSyntax? = null
    private var implicitGain = false
    private val repeatedFilteredDraws = mutableListOf<EffectSyntax.Repeat>()
    private val current get() = tokens[position]
    private fun startsRecruitDelay(): Boolean {
        if (!battlegrounds) return false
        if (current.kind == NEXT_TURN) return true
        val start = if (current.kind == AT) position + 1 else position
        return tokens.getOrNull(start)?.kind == NUMBER && tokens.getOrNull(start + 1)?.kind == TURN &&
                tokens.getOrNull(start + 2)?.text == "后"
    }
    private val owner = TargetSyntax(TargetTypeEnum.HERO, TextSideEnum.FRIENDLY)
    private val self = TargetSyntax(TargetTypeEnum.SELF)
    private val drawnCard = TargetSyntax(TargetTypeEnum.DRAWN_CARD, zones = setOf("HAND"))
    private val equippedWeapon = TargetSyntax(TargetTypeEnum.WEAPON, TextSideEnum.FRIENDLY)
    private val woundedSource =
        RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.Self, "DAMAGE"), IntValue.Constant(0))

    fun parse(): CardSyntax {
        if (!battlegrounds && tokens.any { it.kind == COST } && tokens.any { it.kind == REDUCE }) {
            if (type in setOf("MINION", "SPELL", "WEAPON")) scaledHandCost()?.let { return it }
            if (type == "MINION") handCostTrigger()?.let { return CardSyntax(emptyMap(), listOf(it)) }
            if (type == "SPELL") spellWithHandCostAura()?.let { return it }
        }
        if (!battlegrounds && type in setOf("MINION", "WEAPON", "SPELL"))
            CorruptUpgrade.parse(tokens, type)?.let { return it }
        if (type == "BATTLEGROUND_TRINKET") return trinket()
        if (battlegrounds && type == "MINION" && current.kind == SELL &&
            tokens.getOrNull(position + 1)?.text == "本随从" &&
            tokens.getOrNull(position + 2)?.text == "可" && tokens.getOrNull(position + 3)?.text == "以") {
            position += 4
            expect(GAIN)
            val value = number()
            expect(GOLD)
            take(PERIOD)
            expect(EOF)
            return CardSyntax(emptyMap(), emptyList(), sellValue = value)
        }
        val keywords = linkedMapOf<String, Int>()
        val abilities = mutableListOf<AbilitySyntax>()
        val auras = mutableListOf<AuraSyntax>()
        var overload: Int? = null
        var heroPowerUsesPerTurn: Int? = null
        var allMinionTypes = false
        take(HERO_POWER)
        take(COLON)
        while (current.kind != EOF) {
            if (current.kind in setOf(COMMA, PERIOD)) { position++; continue }
            if (startsHeroPowerLimit()) {
                val parenthesized = take(OPEN_PAREN)
                expect(EVERY)
                expect(TURN)
                val uses = number()
                expect(TIMES)
                take(PERIOD)
                if (parenthesized) expect(CLOSE_PAREN)
                if (uses < 1 || heroPowerUsesPerTurn != null) fail("英雄技能需要唯一的每回合使用次数")
                heroPowerUsesPerTurn = uses
                continue
            }
            if (type == "MINION" && current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == BATTLECRY &&
                tokens.getOrNull(position + 2)?.kind == WILL && tokens.getOrNull(position + 3)?.kind == TRIGGER) {
                position += 4
                val repetitions = number()
                if (repetitions < 2) fail("战吼倍率必须至少为两次")
                expect(TIMES)
                val active = RuleCondition.Not(keywordCondition("DORMANT"))
                auras += AuraSyntax(TargetSyntax(TargetTypeEnum.CONTROLLER), mapOf("EXTRA_BATTLECRIES_BASE" to repetitions - 1), active)
                continue
            }
            if (!battlegrounds && type == "MINION" && current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == HERO_POWER &&
                tokens.getOrNull(position + 2)?.kind == WILL && tokens.getOrNull(position + 3)?.kind == EXTRA) {
                position += 4
                expect(DAMAGE)
                val bonus = number()
                if (bonus <= 0) fail("英雄技能额外伤害需要正数")
                measure("点")
                expect(DAMAGE_UNIT)
                val active = RuleCondition.Not(keywordCondition("DORMANT"))
                auras += AuraSyntax(TargetSyntax(TargetTypeEnum.CONTROLLER), mapOf("CURRENT_HEROPOWER_DAMAGE_BONUS" to bonus), active)
                continue
            }
            if (battlegrounds && type == "MINION" && take(SPELLCRAFT)) {
                expect(COLON)
                if (current.kind == EOF) fail("塑造法术缺少衍生法术描述")
                return CardSyntax(keywords, abilities, auras, overload, allMinionTypes,
                    spellcraftBody = tokens.subList(position, tokens.lastIndex).map { it.text })
            }
            if (!battlegrounds && type == "SPELL" && current.kind == WHEN_EVENT &&
                (takePhrase("当你使用或弃掉这张牌时") || takePhrase("当你使用或弃掉本牌时"))
            ) {
                expect(COMMA)
                abilityKind = "triggered"
                abilityEvent = "DISCARDED"
                val body = sequence()
                when (val effect = body.singleOrNull()) {
                    is EffectSyntax.Draw -> if (effect.afterDraw.isNotEmpty()) fail("弃牌触发的抽牌需要明确的后续效果")
                    is EffectSyntax.Destroy -> if (effect.target.mode != TargetModeEnum.RANDOM) fail("弃牌触发需要随机消灭目标")
                    is EffectSyntax.Damage -> if (effect.target.mode != TargetModeEnum.RANDOM) fail("弃牌触发需要随机伤害目标")
                    is EffectSyntax.SplitDamage, is EffectSyntax.SummonRandomMinion -> Unit
                    else -> fail("使用或弃置法术需要无指定目标的抽牌、随机召唤、消灭或伤害效果")
                }
                expect(EOF)
                abilities += AbilitySyntax("onPlay", body)
                abilities += AbilitySyntax("triggered", body, "DISCARDED", RuleCondition.SourceIsEventTarget)
                break
            }
            if (take(IF_DISCARD_SELF)) {
                if (!battlegrounds || type != "SPELL") fail("此弃牌触发需要酒馆法术")
                expect(COMMA)
                val cap = effect(false).singleOrNull() as? EffectSyntax.RaiseTavernGoldCap ?: fail("尚未解析此弃牌触发效果")
                abilities += AbilitySyntax("triggered", listOf(cap), "DISCARDED", RuleCondition.SourceIsEventTarget)
                take(PERIOD)
                expect(EOF)
                break
            }
            if (type == "SPELL" && take(SECRET)) {
                expect(COLON)
                if (current.kind in setOf(AT, WHEN_EVENT) && tokens.getOrNull(position + 1)?.kind == FRIENDLY &&
                    tokens.getOrNull(position + 2)?.kind == TURN) {
                    val turn = trigger()
                    if (turn.event != "TURN_STARTED" || turn.condition != RuleCondition.ControllerTurn()) fail("奥秘需要己方回合开始")
                    abilityKind = "triggered"
                    abilityEvent = turn.event
                    val buff = sequence().singleOrNull() as? EffectSyntax.Buff ?: fail("回合开始奥秘需要全体友方随从增益")
                    if (buff.target != TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY) || current.kind != EOF)
                        fail("回合开始奥秘需要全体友方随从增益")
                    val recipients = buff.target.copy(excludeDormantAndUntouchable = true)
                    abilities += AbilitySyntax(abilityKind, listOf(buff.copy(target = recipients)), turn.event,
                        turn.condition, secret = true, resolutionCondition = presenceCondition(recipients))
                    keywords["奥秘"] = 1
                    continue
                }
                if (current.kind == AT && tokens.getOrNull(position + 1)?.kind == OPPONENT &&
                    tokens.getOrNull(position + 2)?.kind in setOf(CAST, PLAY)) {
                    abilities += afterOpponentPlaySecret()
                    keywords["奥秘"] = 1
                    continue
                }
                val afterAttack = take(AT)
                if (!afterAttack) expect(WHEN_EVENT)
                if (current.kind == NUMBER) {
                    if (number() != 1) fail("攻击宣告必须针对一个角色")
                    measure("个")
                }
                if (!afterAttack && current.kind in setOf(ENEMY, MINION)) {
                    abilities += attackingMinionSecret()
                    keywords["奥秘"] = 1
                    continue
                }
                expect(FRIENDLY)
                val victim = if (take(HERO)) "HERO" else {
                    expect(MINION)
                    "MINION"
                }
                if (!afterAttack && victim == "MINION" && take(DEAD)) {
                    if (battlegrounds) fail("酒馆随从死亡奥秘需要战斗阶段")
                    if (expect(WHEN).text != "时") fail("死亡奥秘需要随从死亡时的事件")
                    expect(COMMA)
                    if (!takeSameCostSummon()) fail("死亡奥秘需要召唤同费随从")
                    take(PERIOD)
                    expect(EOF)
                    val dead = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
                    val room = friendlyBoardHasRoom()
                    val friendlyDeath = eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, victim, false,
                        controller = IntValue.LastKnownTargetTag("CONTROLLER"))
                    abilities += AbilitySyntax("triggered", listOf(EffectSyntax.SummonRandomMinion(null, printedCostOf = dead)),
                        "DIED", RuleCondition.All(listOf(RuleCondition.ControllerTurn(false), friendlyDeath, room)),
                        secret = true, resolutionCondition = room)
                    keywords["奥秘"] = 1
                    break
                }
                expect(HURT)
                expect(ATTACK_ACTION)
                if (afterAttack) {
                    if (expect(WHEN).text != "后") fail("攻击后奥秘需要完成一次攻击")
                } else if (current.kind == WHEN && current.text == "时") position++
                expect(COMMA)
                abilityKind = "triggered"
                abilityEvent = if (afterAttack) "ATTACKED" else "ATTACK_DECLARED"
                val defender = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
                if (victim == "MINION") {
                    if (battlegrounds) fail("酒馆随从遇袭需要战斗阶段")
                    previous = defender
                }
                val effects = sequence()
                if (effects.isEmpty() || current.kind != EOF) fail("奥秘缺少完整的攻击触发效果")
                val condition = RuleCondition.All(listOf(
                    RuleCondition.ControllerTurn(false),
                    eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, victim, false)
                ))
                val effect = effects.singleOrNull()
                val inPlay = RuleCondition.InPlay(EntitySelector.EventTarget)
                val resolutionCondition = when {
                    effect is EffectSyntax.Summon -> friendlyBoardHasRoom()
                    effect is EffectSyntax.CopyTarget && effect.target == defender ->
                        RuleCondition.All(listOf(inPlay, friendlyBoardHasRoom()))
                    victim == "HERO" -> RuleCondition.Always
                    effect is EffectSyntax.Keyword && effect.target == defender && effect.name == "圣盾" ->
                        RuleCondition.All(listOf(inPlay, RuleCondition.Not(keywordCondition("DIVINE_SHIELD", EntitySelector.EventTarget))))
                    effect is EffectSyntax.Buff && effect.target == defender -> inPlay
                    effect is EffectSyntax.Evolve && effect.target == defender.copy(excludeDormantAndUntouchable = true) -> inPlay
                    else -> fail("随从遇袭奥秘缺少可结算的效果")
                }
                abilities += AbilitySyntax(abilityKind, effects, abilityEvent, condition, secret = true, resolutionCondition = resolutionCondition)
                keywords["奥秘"] = 1
                continue
            }
            if (current.kind == ALTERNATIVE) {
                val fatigue = abilities.singleOrNull()?.effects?.singleOrNull() as? EffectSyntax.Fatigue
                if (fatigue?.reward != null) {
                    val alternate = tokens.subList(position + 1, tokens.lastIndex)
                    val amount = alternate.indexOfFirst { it.text == "{0}" }
                    if (amount < 1 || alternate[amount - 1].kind != HURT || alternate.getOrNull(amount + 1)?.text != "点" ||
                        alternate.getOrNull(amount + 2)?.kind != FATIGUE_DAMAGE ||
                        alternate.filterIndexed { index, _ -> index != amount && index != amount + 1 }.map { it.text } !=
                        tokens.take(position).map { it.text }) fail("备用描述必须保留同一疲劳效果并仅显示本次疲劳值")
                    break
                }
                if (type != "HERO_POWER") fail("备用描述需要英雄技能来源")
                // @ 后为英雄技能受其他效果修改时的显示文本，基础规则使用首段描述。
                CardTextGrammar(tokens.drop(position + 1), type).parse()
                break
            }
            if (type == "WEAPON" && take(KEEP_DURABILITY)) {
                keywords["免疫"] = 1
                continue
            }
            if (type == "WEAPON" && current.kind == WHEN_EVENT && tokens.getOrNull(position + 1)?.kind == YOU &&
                tokens.getOrNull(position + 2)?.kind == CONTROLS &&
                tokens.subList(position, tokens.size).takeWhile { it.kind !in setOf(PERIOD, EOF) }.any { it.kind == KEEP_DURABILITY }) {
                position += 3
                val minion = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, excludeDormantAndUntouchable = true)
                val qualifying = if (current.kind == ATTACK) {
                    val filter = statFilter()
                    expect(OF)
                    expect(MINION)
                    minion.copy(statFilters = listOf(filter))
                } else {
                    if (number() != 1 || expect(MEASURE).text !in setOf("个", "只", "条", "名")) fail("控制条件需要一种友方随从")
                    val race = minionRaces.getValue(expect(RACE).text)
                    take(MINION)
                    minion.copy(race = race)
                }
                if (expect(WHEN).text != "时") fail("耐久保护需要持续条件")
                expect(COMMA)
                expect(KEEP_DURABILITY)
                auras += AuraSyntax(self, mapOf("IMMUNE" to 1), presenceCondition(qualifying))
                continue
            }
            if (type == "MINION" && current.kind == AT && tokens.getOrNull(position + 1)?.kind == FRIENDLY &&
                tokens.getOrNull(position + 2)?.kind == TURN && tokens.getOrNull(position + 3)?.text == "时" &&
                tokens.getOrNull(position + 7)?.kind == KEEP_DURABILITY) {
                position += 4
                expect(COMMA)
                expect(FRIENDLY)
                expect(WEAPON)
                expect(KEEP_DURABILITY)
                auras += AuraSyntax(equippedWeapon, mapOf("IMMUNE" to 1), RuleCondition.ControllerTurn(true))
                continue
            }
            if (type == "MINION" && current.kind == WHEN_EVENT && tokens.getOrNull(position + 1)?.kind == HAVE &&
                tokens.getOrNull(position + 2)?.text == "所有" && tokens.getOrNull(position + 3)?.kind == HEALTH
            ) {
                position += 4
                if (expect(WHEN).text != "时") fail("满生命值光环需要持续条件")
                expect(COMMA)
                if (expect(SELF).text != "本随从") fail("满生命值光环需要明确的来源随从")
                expect(POSSESS)
                auras += attackAura(self, RuleCondition.Not(woundedSource))
                continue
            }
            if (type == "WEAPON" && current.kind == WHEN_EVENT && tokens.getOrNull(position + 1)?.kind == FRIENDLY &&
                tokens.getOrNull(position + 2)?.kind == HERO && tokens.getOrNull(position + 3)?.kind == HAVE &&
                tokens.getOrNull(position + 4)?.kind == ARMOR) {
                position += 5
                if (expect(WHEN).text != "时") fail("护甲攻击力光环需要持续条件")
                expect(COMMA)
                expect(POSSESS)
                val armored = RuleCondition.GreaterThan(IntValue.Tag(selector(owner), "ARMOR"), IntValue.Constant(0))
                auras += attackAura(self, armored)
                continue
            }
            if (type == "MINION" && current.kind in setOf(AT, FRIENDLY)) {
                val aura = turnAura()
                if (aura != null) {
                    auras += aura
                    continue
                }
            }
            if (type in setOf("MINION", "WEAPON") && current.kind == IF &&
                tokens.getOrNull(position + 1)?.kind == YOU && tokens.getOrNull(position + 2)?.kind == CONTROLS) {
                position += 3
                if (!take(ANY) && current.kind == NUMBER) {
                    if (number() != 1 || current.text !in setOf("个", "只", "条", "名")) fail("种族存在光环需要单个存在量词")
                    position++
                }
                val other = take(OTHER)
                val race = minionRaces.getValue(expect(RACE).text)
                take(MINION)
                take(COMMA)
                if (current.kind == JOIN && current.text in setOf("则", "便")) position++
                expect(POSSESS)
                val allies = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, other = other,
                    race = race, excludeDormantAndUntouchable = true)
                auras += attackAura(self.copy(excludeDormantAndUntouchable = type == "MINION"), presenceCondition(allies))
                continue
            }
            if (type == "MINION" && current.kind == IF && tokens.getOrNull(position + 1)?.kind == HAS_WEAPON) {
                position += 2
                expect(COMMA)
                if (expect(SELF).text != "本随从") fail("武器条件光环需要明确的来源随从")
                expect(POSSESS)
                val modifier = gain(self, temporary = false).singleOrNull()
                val stats = when {
                    modifier is EffectSyntax.Buff && modifier.stats.keys == setOf("ATK") -> modifier.stats
                    modifier is EffectSyntax.Keyword && modifier.name == "冲锋" -> mapOf("CHARGE" to 1)
                    else -> fail("武器条件光环需要单一攻击力或冲锋增益")
                }
                auras += AuraSyntax(self, stats, presenceCondition(equippedWeapon))
                continue
            }
            if (type == "MINION" && current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == WEAPON &&
                tokens.getOrNull(position + 2)?.kind == POSSESS) {
                position += 3
                auras += attackAura(equippedWeapon, RuleCondition.Always)
                continue
            }
            if (current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == OPPONENT) position++
            if (type == "MINION" && !battlegrounds) {
                val costAura = handCostAura()
                if (costAura != null) {
                    auras += costAura
                    continue
                }
            }
            if (type == "MINION" && takeAttackImmunity()) {
                keywords["攻击时免疫"] = 1
                continue
            }
            if (type == "MINION" && take(FREEZE)) {
                expect(ANY)
                expect(HURT)
                if (expect(SELF).text != "本随从") fail("冻结需要明确的伤害来源")
                expect(DAMAGE_UNIT)
                expect(OF)
                expect(CHARACTER)
                abilities += AbilitySyntax(
                    "triggered", listOf(EffectSyntax.Keyword(TargetSyntax(TargetTypeEnum.EVENT_TARGET), "FROZEN")),
                    "DAMAGED", RuleCondition.SourceIsEventSource
                )
                continue
            }
            when (current.kind) {
                DORMANT -> {
                    if (takePhrase("休眠状态下，")) {
                        if ("休眠" !in keywords) fail("休眠期间的能力需要明确的休眠声明")
                        val timing = trigger()
                        if (timing.event != "TURN_ENDED" || timing.condition != RuleCondition.ControllerTurn()) {
                            fail("休眠期间的触发需要己方回合结束时点")
                        }
                        abilityKind = "triggered"
                        abilityEvent = timing.event
                        val effects = sequence()
                        if (effects.isEmpty()) fail("休眠期间的触发缺少效果")
                        abilities += AbilitySyntax(
                            abilityKind,
                            effects,
                            timing.event,
                            timing.condition,
                            whileDormant = true
                        )
                        continue
                    }
                    if (type != "MINION" || battlegrounds || "休眠" in keywords) fail("休眠需要独立的构筑随从声明")
                    position++
                    if (current.kind != NUMBER) fail("需要明确的休眠回合数")
                    val turns = number()
                    if (turns <= 0) fail("休眠回合数必须为正数")
                    expect(TURN)
                    keywords["休眠"] = turns
                }
                FINALE -> {
                    if (battlegrounds || type !in setOf("MINION", "SPELL", "WEAPON")) fail("压轴需要从手牌打出的构筑卡牌")
                    position++
                    val overheal = take(COMMA)
                    if (overheal) {
                        expect(OVERHEAL)
                        if (type != "MINION") fail("过量治疗需要随从")
                    }
                    expect(COLON)
                    previous = null
                    previousMinion = null
                    selection = null
                    explicitSelection = null
                    abilityKind = "finale"
                    abilityEvent = null
                    val effects = if (current.text == "再") listOf(additionalFinale(abilities.lastOrNull())) else sequence()
                    if (effects.isEmpty()) fail("压轴缺少效果")
                    abilities += AbilitySyntax(abilityKind, effects)
                    if (overheal) abilities += AbilitySyntax("triggered", effects, "OVERHEALED", RuleCondition.SourceIsEventTarget)
                }
                OUTCAST -> {
                    if (battlegrounds || type !in setOf("MINION", "SPELL", "WEAPON")) fail("流放需要可以从手牌打出的构筑卡牌")
                    position++
                    expect(COLON)
                    previous = null
                    previousMinion = null
                    selection = null
                    explicitSelection = null
                    abilityKind = "outcast"
                    abilityEvent = null
                    val effects = if (abilities.singleOrNull()?.effects == listOf(EffectSyntax.Draw(1, TextSideEnum.FRIENDLY)) &&
                        current.text == "再" && tokens.getOrNull(position + 1)?.kind == DRAW) {
                        position += 2
                        val count = number()
                        measure("张")
                        take(CARD)
                        take(PERIOD)
                        listOf(EffectSyntax.Draw(count, TextSideEnum.FRIENDLY))
                    } else sequence()
                    if (effects.isEmpty() || current.kind != EOF) fail("流放缺少完整的出牌效果")
                    if (abilities.isNotEmpty() && (abilities.singleOrNull()?.kind != "onPlay" || effects.singleOrNull() !is EffectSyntax.Draw)) {
                        fail("前置出牌效果与流放效果的组合尚未支持")
                    }
                    abilities += AbilitySyntax(abilityKind, effects)
                }
                COMBO -> {
                    if (type == "SPELL" && !battlegrounds && abilities.singleOrNull()?.kind == "onPlay") {
                        position++
                        expect(COLON)
                        if (!take(INSTEAD)) {
                            if (current.kind == JOIN && current.text in setOf("并", "并且")) position++
                            abilityKind = "combo"
                            val bonus = sequence()
                            if (bonus.singleOrNull()?.isDrawEffect() != true || current.kind != EOF)
                                fail("追加的连击效果需要独立抽牌")
                            abilities += AbilitySyntax(abilityKind, bonus)
                            break
                        }
                        val base = abilities.single()
                        val effect = when (val original = base.effects.singleOrNull()) {
                            is EffectSyntax.Damage -> {
                                expect(DAMAGE)
                                damage(original.target) as? EffectSyntax.Damage ?: fail("连击替换需要直接伤害")
                            }
                            is EffectSyntax.Buff -> {
                                expect(GAIN)
                                gain(original.target, original.temporary).singleOrNull() as? EffectSyntax.Buff
                                    ?: fail("连击替换需要属性增益")
                            }
                            else -> fail("连击替换需要单个伤害或属性增益")
                        }
                        take(PERIOD)
                        expect(EOF)
                        abilities[0] = base.copy(kind = "withoutCombo")
                        abilities += AbilitySyntax("combo", listOf(effect))
                        break
                    }
                    if (type !in setOf(
                            "MINION",
                            "WEAPON"
                        ) || abilities.isNotEmpty() || auras.isNotEmpty() || overload != null
                    )
                        fail("连击需要独立的随从或武器出牌能力")
                    position++
                    if (take(COMMA)) {
                        expect(SPELLBURST)
                        if (type != "MINION") fail("连击与法术迸发共用效果需要随从来源")
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "CARD_RESOLVED"
                        val effects = sequence()
                        val selfGains = effects.isNotEmpty() && effects.all { effect ->
                            when (effect) {
                                is EffectSyntax.Buff -> effect.target == self && !effect.temporary
                                is EffectSyntax.Keyword -> effect.target == self && !effect.temporary
                                else -> false
                            }
                        }
                        if (!selfGains || current.kind != EOF) fail("连击与法术迸发仅支持共用自身属性或关键字增益")
                        abilities += AbilitySyntax("combo", effects)
                        abilities += spellburst(effects)
                        continue
                    }
                    expect(COLON)
                    abilityKind = "combo"
                    val effects = sequence()
                    val supported = when (val effect = effects.singleOrNull()) {
                        is EffectSyntax.Damage -> effect.amount is AmountSyntax.Constant
                        is EffectSyntax.Discover -> !battlegrounds && effect.count == 1
                        is EffectSyntax.Summon -> type == "MINION" && effect.side == TextSideEnum.FRIENDLY && effect.count == 1
                        is EffectSyntax.GainLackeys, EffectSyntax.SelfCopy -> true
                        is EffectSyntax.Buff, is EffectSyntax.Armor, is EffectSyntax.Destroy, is EffectSyntax.Keyword -> true
                        else -> effect?.isDrawEffect() == true
                    }
                    if (!supported || current.kind != EOF) fail("尚未支持此连击效果组合")
                    abilities += AbilitySyntax(abilityKind, effects)
                }
                TRADEABLE -> { keywords["可交易"] = 1; position++ }
                CORRUPTED -> {
                    if (battlegrounds || type !in setOf("SPELL", "MINION", "WEAPON") ||
                        abilities.isNotEmpty() || auras.isNotEmpty() || "已腐蚀" in keywords) {
                        fail("已腐蚀需要构筑卡牌的独立形态声明")
                    }
                    keywords["已腐蚀"] = 1
                    position++
                }
                CLEAVE -> {
                    if (type !in setOf("MINION", "WEAPON")) fail("顺劈需要随从或武器来源")
                    keywords["顺劈"] = 1
                    position++
                }
                KEYWORD -> {
                    if (current.text == "抽到时施放") {
                        if (position != 0 || type != "SPELL" || battlegrounds) fail("抽到时施放需要构筑法术描述的开头")
                        castsWhenDrawn = true
                    }
                    keywords[tokens[position++].text] = 1
                }
                OVERLOAD -> {
                    if (overload != null) fail("卡牌包含重复的过载声明")
                    position++
                    take(COLON)
                    val parenthesized = take(OPEN_PAREN)
                    overload = number()
                    if (parenthesized) expect(CLOSE_PAREN)
                }
                SPELL_POWER -> {
                    position++
                    expect(PLUS)
                    keywords["法术伤害"] = number()
                }
                UNLESS -> {
                    position++
                    if (type != "MINION" || expect(FRIENDLY).text != "你的") fail("攻击限制需要己方英雄护甲")
                    expect(ARMOR)
                    expect(AT_LEAST)
                    val threshold = number()
                    measure("点")
                    expect(COMMA)
                    expect(OTHERWISE)
                    expect(CANT_ATTACK)
                    if (current.kind !in setOf(PERIOD, EOF)) fail("护甲条件需要完整的无法攻击描述")
                    val armor = IntValue.Tag(selector(owner), "ARMOR")
                    auras += AuraSyntax(self, mapOf("CANT_ATTACK" to 1), RuleCondition.LessThan(armor, IntValue.Constant(threshold)))
                }

                CANT_ATTACK -> {
                    position++
                    if (take(HERO)) {
                        if (type !in setOf("MINION", "WEAPON")) fail("攻击英雄限制需要随从或武器来源")
                        keywords["无法攻击英雄"] = 1
                    } else keywords["无法攻击"] = 1
                }

                ENRAGE -> auras += woundedAttackAura()
                FRIENDLY, ENEMY, OTHER, ALL, SELF, DAMAGED, ADJACENT, RACE, IN_TAVERN -> {
                    if (current.kind == SELF && tokens.getOrNull(position + 1)?.kind == DAMAGED ||
                        current.kind == DAMAGED && tokens.getOrNull(position + 1)?.kind == WHEN) {
                        auras += woundedAttackAura()
                        continue
                    }
                    if (current.kind == SELF && current.text == "本随从" &&
                        tokens.getOrNull(position + 1)?.kind == POSSESS &&
                        tokens.getOrNull(position + 2)?.kind == ALL_MINION_TYPES) {
                        if (type != "MINION") fail("全部随从类型需要随从来源")
                        allMinionTypes = true
                        position += 3
                        continue
                    }
                    if (type !in setOf("MINION", "WEAPON")) {
                        previous = null
                        previousMinion = null
                        selection = null
                        explicitSelection = null
                        abilityKind = if (type == "SPELL") "onPlay" else "activated"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("能力缺少效果")
                        abilities += AbilitySyntax(abilityKind, effects)
                        continue
                    }
                    val recipient = target()
                    if (recipient.mode != TargetModeEnum.ALL) fail("持续光环不能要求选择或随机目标")
                    if (recipient == owner && takeAttackImmunity()) {
                        if (type == "WEAPON") keywords["攻击时免疫"] = 1
                        else auras += AuraSyntax(owner, mapOf("IMMUNE_WHILE_ATTACKING" to 1))
                        continue
                    }
                    if (type == "MINION" && recipient == owner && current.kind == KEYWORD && current.text == "免疫" &&
                        tokens.getOrNull(position + 1)?.kind in setOf(PERIOD, EOF)
                    ) {
                        position++
                        auras += AuraSyntax(owner, mapOf("IMMUNE" to 1))
                        continue
                    }
                    expect(POSSESS)
                    val modifiers = gain(recipient, temporary = false)
                    val auraKeyword = (modifiers.singleOrNull() as? EffectSyntax.Keyword)?.name?.let(cardKeywordTags::get)
                    val keywordRecipient = when (auraKeyword) {
                        "RUSH", "CHARGE", "POISONOUS" -> recipient == TargetSyntax(
                            TargetTypeEnum.MINION,
                            TextSideEnum.FRIENDLY,
                            other = recipient.other,
                            race = recipient.race
                        )

                        "ELUSIVE" -> recipient == owner || recipient == TargetSyntax(
                            TargetTypeEnum.MINION,
                            TextSideEnum.FRIENDLY
                        ) ||
                                recipient == TargetSyntax(TargetTypeEnum.MINION, adjacentTo = self)

                        "WINDFURY" -> recipient == TargetSyntax(TargetTypeEnum.MINION, adjacentTo = self)
                        else -> false
                    }
                    if (type == "MINION" && auraKeyword != null && keywordRecipient) {
                        auras += AuraSyntax(recipient, mapOf(auraKeyword to 1))
                        continue
                    }
                    if (modifiers.any { it !is EffectSyntax.Buff }) fail("持续光环暂只支持数值属性")
                    val stats = linkedMapOf<String, Int>()
                    modifiers.filterIsInstance<EffectSyntax.Buff>().forEach { buff ->
                        buff.stats.forEach { (tag, amount) -> stats[tag] = (stats[tag] ?: 0) + amount }
                    }
                    if (recipient.inTavern) {
                        if (type != "MINION" || stats.any { (tag, amount) -> tag !in setOf("ATK", "HEALTH") || amount <= 0 })
                            fail("酒馆商品光环需要随从来源及正数攻血")
                        auras += AuraSyntax(recipient, stats, RuleCondition.Not(keywordCondition("DORMANT")))
                    } else auras += AuraSyntax(recipient, stats)
                }
                else -> {
                    previous = null
                    previousMinion = null
                    selection = null
                    explicitSelection = null
                    var event: String? = null
                    var attackTiming: AttackTimingEnum? = null
                    var triggeredByControllerPlay = false
                    abilityEvent = null
                    val battlecryCombatStart =
                        current.kind == BATTLECRY && tokens.getOrNull(position + 1)?.kind == COMMA &&
                                tokens.getOrNull(position + 2)?.kind == COMBAT_START
                    if (current.kind == COMBAT_START || battlecryCombatStart) {
                        if (!battlegrounds || type != "MINION") fail("战斗开始时需要酒馆随从来源")
                        if (battlecryCombatStart) position += 2
                        expect(COMBAT_START)
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "TAVERN_COMBAT_STARTED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("战斗开始时缺少效果")
                        if (battlecryCombatStart) abilities += AbilitySyntax("battlecry", effects)
                        abilities += AbilitySyntax(
                            abilityKind,
                            effects,
                            abilityEvent,
                            RuleCondition.SourceIsEventTarget
                        )
                        continue
                    }
                    if (take(AVENGE)) {
                        if (!battlegrounds || type != "MINION") fail("复仇需要酒馆随从")
                        expect(OPEN_PAREN)
                        val count = scriptStatValue()
                        expect(CLOSE_PAREN)
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "TAVERN_FRIENDLY_MINION_DIED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("复仇缺少效果")
                        abilities += AbilitySyntax(abilityKind, effects, abilityEvent, avengeCount = count)
                        continue
                    }
                    if (take(OVERHEAL)) {
                        if (type != "MINION" || battlegrounds) fail("过量治疗需要构筑随从")
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "OVERHEALED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("过量治疗缺少效果")
                        abilities += AbilitySyntax(abilityKind, effects, abilityEvent, RuleCondition.SourceIsEventTarget)
                        continue
                    }
                    val battlecrySpellburst = current.kind == BATTLECRY && tokens.getOrNull(position + 1)?.kind == COMMA &&
                            tokens.getOrNull(position + 2)?.kind == SPELLBURST
                    val battlecryFrenzy = current.kind == BATTLECRY && tokens.getOrNull(position + 1)?.kind == COMMA &&
                            tokens.getOrNull(position + 2)?.kind == FRENZY
                    if (current.kind == FRENZY || battlecryFrenzy) {
                        if (type != "MINION" || battlegrounds || abilities.any { it.consumedKeyword == "FRENZY" }) fail("暴怒需要构筑随从及唯一的暴怒效果")
                        if (battlecryFrenzy) position += 2
                        expect(FRENZY)
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "DAMAGED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("暴怒缺少效果")
                        if (battlecryFrenzy) abilities += AbilitySyntax("battlecry", effects)
                        val ready = RuleCondition.HasTag(EntitySelector.Self, "FRENZY", "1")
                        val survived = RuleCondition.All(listOf(RuleCondition.SourceIsEventTarget, RuleCondition.EventTargetSurvivedDamage, ready))
                        abilities += AbilitySyntax(abilityKind, effects, abilityEvent, survived, consumedKeyword = "FRENZY", resolutionCondition = ready)
                        continue
                    }
                    if (current.kind == SPELLBURST || battlecrySpellburst) {
                        if (type != "MINION" || abilities.any { it.consumedKeyword == "SPELLBURST" }) fail("法术迸发需要随从及唯一的迸发效果")
                        if (battlecrySpellburst) position += 2
                        expect(SPELLBURST)
                        val deathrattle = take(COMMA)
                        if (deathrattle) expect(DEATHRATTLE)
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "CARD_RESOLVED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("法术迸发缺少效果")
                        if (battlecrySpellburst) abilities += AbilitySyntax("battlecry", effects)
                        if (deathrattle) abilities += AbilitySyntax("deathrattle", effects)
                        abilities += spellburst(effects)
                        continue
                    }
                    val battlecryInspire = current.kind == BATTLECRY && tokens.getOrNull(position + 1)?.kind == COMMA &&
                            tokens.getOrNull(position + 2)?.kind == INSPIRE
                    if (current.kind == INSPIRE || battlecryInspire) {
                        if (type != "MINION") fail("激励需要随从来源")
                        if (battlecryInspire) position += 2
                        expect(INSPIRE)
                        expect(COLON)
                        abilityKind = "triggered"
                        abilityEvent = "HERO_POWER_RESOLVED"
                        val effects = sequence()
                        if (effects.isEmpty()) fail("激励缺少效果")
                        if (battlecryInspire) abilities += AbilitySyntax("battlecry", effects)
                        abilities += AbilitySyntax(abilityKind, effects, abilityEvent, RuleCondition.ControllerTurn())
                        continue
                    }
                    var condition: RuleCondition? = null
                    val kinds = mutableListOf<String>()
                    val conditionalTiming = type == "MINION" && current.kind == IF && tokens.getOrNull(position + 1)?.kind == AT
                    if (conditionalTiming) position++
                    abilityKind = when {
                        battlegrounds && type == "MINION" && takePhrase("发动") -> {
                            expect(OPEN_PAREN)
                            if (!take(STATS_PLACEHOLDER)) expect(NUMBER)
                            expect(CLOSE_PAREN)
                            "activated"
                        }
                        take(BATTLECRY) -> "battlecry"
                        take(DEATHRATTLE) -> "deathrattle"
                        take(RALLY) -> "rally"
                        take(AWAKEN) -> {
                            if ("休眠" !in keywords) fail("唤醒时的效果需要休眠随从")
                            expect(WHEN)
                            expect(COMMA)
                            event = "AWAKENED"
                            abilityEvent = event
                            condition = RuleCondition.SourceIsEventTarget
                            "triggered"
                        }
                        current.kind in setOf(AT, EVERY, WHEN_EVENT) && (type in setOf("MINION", "WEAPON") ||
                                battlegrounds && type == "HERO_POWER" && tokens.getOrNull(position + 1)?.kind == YOU &&
                                tokens.getOrNull(position + 2)?.kind == BUY) -> {
                            val trigger = trigger()
                            event = trigger.event
                            attackTiming = trigger.attackTiming
                            triggeredByControllerPlay = trigger.triggeredByControllerPlay
                            abilityEvent = event
                            condition = trigger.condition
                            "triggered"
                        }
                        type == "SPELL" -> "onPlay"
                        type in setOf("HERO_POWER", "LOCATION") -> "activated"
                        current.kind == CHOOSE && type in setOf("MINION", "WEAPON") -> "onPlay"
                        else -> fail("期望战吼、亡语或触发时机")
                    }
                    if (abilityKind in setOf("battlecry", "deathrattle") && type !in setOf("MINION", "WEAPON")) {
                        fail("该卡牌类型不能直接注册$abilityKind")
                    }
                    kinds += abilityKind
                    while (current.kind == COMMA && tokens.getOrNull(position + 1)?.kind in setOf(BATTLECRY, DEATHRATTLE, RALLY)) {
                        position++
                        kinds += when {
                            take(BATTLECRY) -> "battlecry"
                            take(RALLY) -> "rally"
                            else -> { expect(DEATHRATTLE); "deathrattle" }
                        }
                    }
                    if ("deathrattle" in kinds) abilityKind = "deathrattle"
                    if ("rally" in kinds) {
                        if (!battlegrounds || type != "MINION" || kinds.any { it !in setOf("battlecry", "deathrattle", "rally") })
                            fail("进击需要酒馆随从来源，可与战吼或亡语共用效果")
                        keywords["进击"] = 1
                        if (kinds.size == 1) {
                            abilityKind = "triggered"
                            abilityEvent = "ATTACK_DECLARED"
                            previous = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
                        }
                    }
                    take(COLON)
                    val effects = if (conditionalTiming) {
                        if (event != "TURN_ENDED" || current.kind !in setOf(YOU, OPPONENT))
                            fail("条件前置的回合结束触发需要玩家控制条件")
                        listOf(countConditional(stopAtChoice = false))
                    } else sequence()
                    if (effects.isEmpty()) fail("能力缺少效果")
                    if (effects.first() == EffectSyntax.RewindHeroDamage)
                        condition = RuleCondition.All(listOf(RuleCondition.InFriendlyRecruit, requireNotNull(condition)))
                    kinds.distinct().forEach { kind ->
                        if (kind == "rally") {
                            if (effects.any { !it.isRallyBoardEffect() }) fail("进击缺少对应的战斗结算机制")
                            abilities += AbilitySyntax("triggered", effects, "ATTACK_DECLARED", RuleCondition.Rally)
                        } else abilities += AbilitySyntax(
                            kind, effects, event, condition, attackTiming,
                            triggeredByControllerPlay = triggeredByControllerPlay
                        )
                    }
                }
            }
        }
        if (abilities.isEmpty() && overload == null && type in setOf("SPELL", "HERO_POWER", "LOCATION")) fail("缺少可执行效果")
        if ("休眠" in keywords) {
            if (abilities.any { it.kind != "triggered" } || auras.isNotEmpty()) fail("休眠随从的非触发能力需要明确结算时机")
            abilities.replaceAll { ability ->
                val state = RuleCondition.HasTag(EntitySelector.Self, "DORMANT", if (ability.whileDormant) "1" else "0")
                if (ability.event == "AWAKENED") ability else ability.copy(
                    condition = RuleCondition.All(listOf(state, requireNotNull(ability.condition))),
                    resolutionCondition = RuleCondition.All(listOf(state, ability.resolutionCondition))
                )
            }
        }
        if (repeatedFilteredDraws.any { repeated -> abilities.none { it.effects.singleOrNull() === repeated } }) {
            fail("多张筛选抽牌暂只支持独立效果")
        }
        return CardSyntax(keywords, abilities, auras, overload, allMinionTypes, heroPowerUsesPerTurn = heroPowerUsesPerTurn)
    }

    private fun EffectSyntax.isDrawEffect(): Boolean = this is EffectSyntax.Draw || this is EffectSyntax.DrawFiltered ||
            this is EffectSyntax.Repeat && effect is EffectSyntax.DrawFiltered

    private fun EffectSyntax.isRallyBoardEffect(): Boolean {
        val target = when (this) {
            is EffectSyntax.Buff -> target
            is EffectSyntax.ScriptStatBuff -> target
            is EffectSyntax.Keyword -> target
            is EffectSyntax.Damage -> target
            is EffectSyntax.Summon, is EffectSyntax.AddToHand, is EffectSyntax.IncreaseTavernSpellStats -> return true
            is EffectSyntax.PermanentTavernGain -> return effects.all { it.isRallyBoardEffect() }
            is EffectSyntax.RepeatEffects -> return effects.all { it.isRallyBoardEffect() }
            is EffectSyntax.Repeat -> return effect.isRallyBoardEffect()
            else -> return false
        }
        return target.mode != TargetModeEnum.CHOSEN && !target.inTavern && target.zones == setOf("PLAY")
    }

    private fun startsHeroPowerLimit(): Boolean {
        if (!battlegrounds || type != "HERO_POWER") return false
        val start = if (current.kind == OPEN_PAREN) position + 1 else position
        return tokens.getOrNull(start)?.kind == EVERY && tokens.getOrNull(start + 1)?.kind == TURN &&
                tokens.getOrNull(start + 2)?.kind == NUMBER && tokens.getOrNull(start + 3)?.kind == TIMES
    }

    private fun trinket(): CardSyntax {
        if (current.kind in setOf(EVERY, AT) && tokens.getOrNull(position + 1)?.kind == YOU &&
            tokens.getOrNull(position + 2)?.kind in setOf(CAST, PLAY, PREPOSITION)
        ) {
            val timing = trigger()
            abilityKind = "triggered"
            abilityEvent = timing.event
            val effects = sequence()
            if (effects.isEmpty()) fail("饰品施法触发缺少效果")
            expect(EOF)
            val ability = AbilitySyntax(abilityKind, effects, timing.event, timing.condition)
            val buff = effects.singleOrNull() as? EffectSyntax.ScriptStatBuff
            val spellTarget = TargetSyntax(TargetTypeEnum.SPELL_TARGET)
            val liveTarget = spellTarget.copy(condition = RuleCondition.InPlay(EntitySelector.Self))
            val trinket = if (buff != null && buff.target == liveTarget) {
                ability.copy(
                    effects = listOf(buff.copy(target = spellTarget)),
                    resolutionCondition = RuleCondition.InPlay(EntitySelector.SpellTarget),
                )
            } else ability
            return CardSyntax(emptyMap(), listOf(trinket))
        }
        if (current.kind == STEAL_FROM_TAVERN) {
            val acquired = effect(false)
            expect(PERIOD)
            val timing = trigger()
            if (timing.event != "TURN_ENDED") fail("饰品偷取需要明确的回合结束时点")
            expect(REPEAT)
            expect(THIS_EFFECT)
            take(PERIOD)
            expect(EOF)
            return CardSyntax(emptyMap(), listOf(
                AbilitySyntax("triggered", acquired, "TRINKET_ACQUIRED", RuleCondition.SourceIsEventTarget),
                AbilitySyntax("triggered", acquired, timing.event, timing.condition)))
        }
        val randomReward = current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == GAIN
        if (randomReward || take(GAIN)) {
            val effects = if (randomReward) effect(false)
            else if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.text == "张") {
                listOf(addToHand(TextSideEnum.FRIENDLY))
            } else {
                val gold = gain(owner, false).singleOrNull() as? EffectSyntax.GainGold ?: fail("饰品取得效果需要明确的铸币数量")
                expect(PERIOD)
                val cap = effect(false).singleOrNull() as? EffectSyntax.RaiseTavernGoldCap ?: fail("尚未解析此饰品的后续取得效果")
                listOf(gold, cap)
            }
            take(PERIOD)
            expect(EOF)
            return CardSyntax(emptyMap(), listOf(AbilitySyntax("triggered", effects,
                "TRINKET_ACQUIRED", RuleCondition.SourceIsEventTarget)))
        }
        if (current.kind == FRIENDLY) {
            val group = target()
            if (group.type != TargetTypeEnum.MINION || group.side != TextSideEnum.FRIENDLY ||
                group.mode != TargetModeEnum.ALL || group.zones != setOf("PLAY"))
                fail("饰品属性光环需要己方战场随从")
            expect(POSSESS)
            val buff = gain(group, false).singleOrNull() as? EffectSyntax.Buff ?: fail("饰品光环需要固定的攻血数值")
            if (buff.stats.keys.any { it !in setOf("ATK", "HEALTH") }) fail("饰品光环需要攻血属性")
            take(PERIOD)
            expect(EOF)
            return CardSyntax(emptyMap(), emptyList(), listOf(AuraSyntax(
                group.copy(excludeDormantAndUntouchable = true), buff.stats, RuleCondition.Always)))
        }
        if (current.kind != AT || tokens.getOrNull(position + 1)?.kind !in setOf(EVERY, FRIENDLY) ||
            tokens.getOrNull(position + 2)?.kind != TURN || tokens.getOrNull(position + 3)?.kind != END)
            fail("尚未解析此饰品的生效时点或取得效果")
        val timing = trigger()
        abilityKind = "triggered"
        abilityEvent = timing.event
        fun recipients(group: TargetSyntax): TargetSyntax {
            if (group.type != TargetTypeEnum.MINION || group.side != TextSideEnum.FRIENDLY ||
                group.mode != TargetModeEnum.ALL || group.zones != setOf("PLAY"))
                fail("饰品回合结束效果需要明确的己方战场随从增益")
            return group.copy(excludeDormantAndUntouchable = true)
        }
        val effects = sequence().map { effect -> when (effect) {
            is EffectSyntax.RaiseTavernGoldCap, is EffectSyntax.CopyLastTavernSpell -> effect
            is EffectSyntax.Buff -> effect.copy(target = recipients(effect.target))
            is EffectSyntax.ScriptStatBuff -> effect.copy(target = recipients(effect.target))
            else -> fail("尚未解析此饰品的回合结束效果")
        } }
        if (effects.isEmpty()) fail("饰品回合结束触发缺少效果")
        expect(EOF)
        return CardSyntax(emptyMap(), listOf(AbilitySyntax(abilityKind, effects, timing.event, timing.condition)))
    }

    private fun friendlyBoardHasRoom(): RuleCondition {
        val board = selector(TargetSyntax(TargetTypeEnum.MINION_OR_LOCATION, TextSideEnum.FRIENDLY))
        return RuleCondition.LessThan(IntValue.Count(board), IntValue.Constant(7))
    }

    private fun attackingMinionSecret(): AbilitySyntax {
        if (battlegrounds) fail("酒馆随从攻击需要战斗阶段")
        val side = if (take(ENEMY)) TextSideEnum.ENEMY else TextSideEnum.ANY
        expect(MINION)
        expect(ATTACK_ACTION)
        val attacksHero = take(FRIENDLY)
        if (attacksHero) expect(HERO)
        if (current.kind == WHEN && expect(WHEN).text != "时") fail("需要随从宣告攻击时的奥秘")
        expect(COMMA)
        abilityKind = "triggered"
        abilityEvent = "ATTACK_DECLARED"
        previous = TargetSyntax(TargetTypeEnum.EVENT_SOURCE, side)
        previousMinion = previous
        val effects = sequence()
        val subject = when (val effect = effects.singleOrNull()) {
            is EffectSyntax.ReturnToHand -> effect.target
            is EffectSyntax.Destroy -> effect.target
            else -> fail("未识别攻击随从触发的奥秘效果")
        }
        if (subject.type != TargetTypeEnum.EVENT_SOURCE || current.kind != EOF) fail("奥秘需要作用于攻击随从")
        val attacker = EntitySelector.EventSource
        val condition = RuleCondition.All(buildList {
            add(RuleCondition.ControllerTurn(false))
            add(eventCondition(attacker, side, "MINION", false))
            if (attacksHero) add(eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, "HERO", false))
        })
        return AbilitySyntax(abilityKind, effects, abilityEvent, condition, secret = true,
            resolutionCondition = RuleCondition.InPlay(attacker, requireAlive = true))
    }

    private fun afterOpponentPlaySecret(): AbilitySyntax {
        expect(AT)
        expect(OPPONENT)
        val spell = take(CAST)
        if (!spell) expect(PLAY)
        if (!spell && take(HERO_POWER)) {
            if (expect(WHEN).text != "后") fail("奥秘需要对手的英雄技能结算完毕")
            expect(COMMA)
            abilityKind = "triggered"
            abilityEvent = "HERO_POWER_RESOLVED"
            val hit = sequence().singleOrNull() as? EffectSyntax.Damage ?: fail("英雄技能后奥秘需要随机敌方伤害")
            if (hit.target != TargetSyntax(TargetTypeEnum.CHARACTER, TextSideEnum.ENEMY, TargetModeEnum.RANDOM) ||
                hit.amount !is AmountSyntax.Constant || current.kind != EOF) fail("英雄技能后奥秘需要随机敌方伤害")
            val target = hit.target.copy(excludeDormantAndUntouchable = true)
            val opposingPower = eventCondition(EntitySelector.EventSource, TextSideEnum.ENEMY, "HERO_POWER", false)
            return AbilitySyntax(abilityKind, listOf(hit.copy(target = target)), abilityEvent,
                RuleCondition.All(listOf(RuleCondition.ControllerTurn(false), opposingPower)),
                secret = true, resolutionCondition = presenceCondition(target.copy(mode = TargetModeEnum.ALL)))
        }
        if (number() != 1) fail("出牌触发需要一张牌")
        measure(if (spell) "个" else "张")
        expect(if (spell) SPELL else MINION)
        if (!spell) expect(CARD)
        if (expect(WHEN).text != "后") fail("奥秘需要对手的卡牌结算完毕")
        expect(COMMA)
        val played = eventCondition(EntitySelector.EventTarget, TextSideEnum.ENEMY, if (spell) "SPELL" else "MINION", false)
        abilityKind = "triggered"
        abilityEvent = "CARD_RESOLVED"
        val minion = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
        if (!spell) previous = minion
        val effect = sequence().singleOrNull() ?: fail("出牌后奥秘需要单一效果")
        if (current.kind != EOF) fail("出牌后奥秘需要完整的效果描述")
        val liveOpponent = RuleCondition.All(listOf(RuleCondition.InPlay(EntitySelector.EventTarget), played,
            RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.EventTarget, "HEALTH"), IntValue.Tag(EntitySelector.EventTarget, "DAMAGE"))))
        val program: EffectSyntax
        val condition: RuleCondition
        when {
            effect is EffectSyntax.Summon && effect.side == TextSideEnum.FRIENDLY || effect is EffectSyntax.SummonRandomMinion -> {
                program = effect
                condition = friendlyBoardHasRoom()
            }
            !spell && effect is EffectSyntax.CopyTarget && effect.target == minion -> {
                program = effect
                condition = RuleCondition.All(listOf(liveOpponent, friendlyBoardHasRoom()))
            }
            !spell && effect is EffectSyntax.Buff && effect.target == TargetSyntax(
                TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, TargetModeEnum.RANDOM, zones = setOf("HAND")
            ) -> {
                program = effect
                condition = presenceCondition(effect.target.copy(mode = TargetModeEnum.ALL))
            }
            !spell && (effect is EffectSyntax.Damage && effect.target == minion || effect is EffectSyntax.Transform && effect.target == minion) -> {
                program = effect
                condition = RuleCondition.All(listOf(liveOpponent,
                    RuleCondition.HasTag(EntitySelector.EventTarget, "DORMANT", "0"),
                    RuleCondition.HasTag(EntitySelector.EventTarget, "UNTOUCHABLE", "0")))
            }
            spell && effect is EffectSyntax.Draw && effect.side == TextSideEnum.FRIENDLY -> {
                program = effect
                condition = RuleCondition.LessThan(IntValue.Count(EntitySelector.InZone("HAND")),
                    IntValue.Tag(EntitySelector.Controller, "MAXHANDSIZE"))
            }
            spell && effect is EffectSyntax.Destroy && effect.target == TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.ENEMY, TargetModeEnum.RANDOM) -> {
                val target = effect.target.copy(excludeDormantAndUntouchable = true)
                program = effect.copy(target = target)
                condition = presenceCondition(target.copy(mode = TargetModeEnum.ALL))
            }
            else -> fail("出牌后奥秘缺少可结算的效果")
        }
        return AbilitySyntax(abilityKind, listOf(program), abilityEvent,
            RuleCondition.All(listOf(RuleCondition.ControllerTurn(false), played)),
            secret = true, resolutionCondition = condition)
    }

    private fun spellburst(effects: List<EffectSyntax>): AbilitySyntax {
        val condition = RuleCondition.All(listOf(
            eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, "SPELL", false),
            RuleCondition.HasTag(EntitySelector.Self, "SPELLBURST", "1")
        ))
        return AbilitySyntax("triggered", effects, "CARD_RESOLVED", condition, consumedKeyword = "SPELLBURST")
    }

    private fun turnAura(): AuraSyntax? {
        var cursor = position
        fun heroAt(index: Int) = tokens.getOrNull(index)?.kind == FRIENDLY && tokens.getOrNull(index + 1)?.kind == HERO
        val heroFirst = heroAt(cursor)
        if (heroFirst) cursor += 2
        if (tokens.getOrNull(cursor++)?.kind != AT) return null
        if (tokens.getOrNull(cursor)?.kind == YOU) cursor++
        val ownTurn = when (tokens.getOrNull(cursor++)?.kind) {
            FRIENDLY -> true
            ENEMY -> false
            else -> return null
        }
        if (tokens.getOrNull(cursor++)?.kind != TURN) return null
        if (tokens.getOrNull(cursor)?.text == "中") cursor++
        if (tokens.getOrNull(cursor)?.kind == COMMA) cursor++
        val heroLast = !heroFirst && heroAt(cursor)
        if (heroLast) cursor += 2
        val recipient = if (heroFirst || heroLast) owner else self
        val condition = RuleCondition.ControllerTurn(ownTurn)
        val modifier = tokens.getOrNull(cursor) ?: return null
        if (modifier.kind == KEYWORD) {
            val tag = when {
                recipient == owner && modifier.text == "免疫" -> "IMMUNE"
                recipient == self && modifier.text == "扰魔" -> "ELUSIVE"
                else -> return null
            }
            position = cursor + 1
            return AuraSyntax(recipient, mapOf(tag to 1), condition)
        }
        if (modifier.kind != POSSESS) return null
        position = cursor + 1
        if (recipient == owner) return attackAura(owner, condition)
        val stats = linkedMapOf<String, Int>()
        for (effect in gain(self, temporary = false)) {
            if (effect !is EffectSyntax.Buff) fail("随从回合属性光环需要数值增益")
            effect.stats.forEach { (tag, amount) -> stats[tag] = (stats[tag] ?: 0) + amount }
        }
        return AuraSyntax(self, stats, condition)
    }

    private fun scaledHandCost(): CardSyntax? {
        for (comma in tokens.indices) {
            if (tokens[comma].kind != COMMA) continue
            position = comma + 1
            if (!takePhrase("本牌的法力值消耗") && !takePhrase("这张牌的法力值消耗")) continue
            if (current.text == "便") position++
            if (current.kind != REDUCE) continue
            val start = (comma - 1 downTo 0).firstOrNull { tokens[it].kind in setOf(PERIOD, KEYWORD) }?.plus(1) ?: 0
            val metric = tokens.subList(start, comma).joinToString("") { it.number?.toString() ?: it.text }
            val aura = scaledHandCostAura(metric, ::costChange) ?: continue
            if (current.kind != EOF && !take(PERIOD)) fail("自身费用修正含有未支持的限制")
            val remaining = tokens.take(start) + tokens.drop(position)
            val syntax = CardTextGrammar(remaining, type).parse()
            return syntax.copy(auras = syntax.auras + aura)
        }
        position = 0
        return null
    }

    private fun handCostTrigger(): AbilitySyntax? {
        val event = when {
            takePhrase("在你的回合开始时，本牌的") -> TriggerSyntax("TURN_STARTED", RuleCondition.ControllerTurn())
            takePhrase("当本牌在你的手牌中时，") -> {
                if (!takePhrase("每当一个")) fail("手牌减费需要明确的单个死亡随从")
                val side = if (take(FRIENDLY)) TextSideEnum.FRIENDLY else TextSideEnum.ANY
                val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
                if (race == null) expect(MINION) else take(MINION)
                expect(DEAD)
                expect(COMMA)
                TriggerSyntax("DIED", eventCondition(EntitySelector.EventTarget, side, "MINION", false,
                    race = race, controller = IntValue.LastKnownTargetTag("CONTROLLER")))
            }
            takePhrase("本牌在你手中时，你每施放一个法术，本牌的") ->
                TriggerSyntax("CARD_PLAYED", eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, "SPELL", false))
            else -> return null
        }
        expect(COST)
        if (current.text == "便") position++
        if (current.kind != REDUCE) fail("手牌触发需要明确的自身减费")
        val adjustment = costChange()
        take(PERIOD)
        expect(EOF)
        val effect = EffectSyntax.Buff(self, mapOf("COST" to adjustment), false)
        return AbilitySyntax("triggered", listOf(effect), event.event, event.condition, whileInHand = true)
    }

    private fun spellWithHandCostAura(): CardSyntax? {
        val comma = tokens.indexOfLast { it.kind == COMMA }
        val sentence = (comma - 1 downTo 1).firstOrNull { tokens[it].kind == PERIOD } ?: return null
        if (tokens[sentence + 1].kind != IF) return null
        position = comma + 1
        if (!(takePhrase("本牌的法力值消耗") || takePhrase("这张牌的法力值消耗")) || current.kind != REDUCE) {
            position = 0
            return null
        }
        val adjustment = costChange()
        take(PERIOD)
        expect(EOF)
        position = sentence + 1
        val condition = when {
            takePhrase("如果你的手牌中有") -> handPresenceCondition(listOf(handCardFilter()))
            takePhrase("如果你的牌库中有") -> {
                val minimum = number()
                if (minimum < 1 || !takePhrase("张或以上的牌")) fail("牌库数量条件需要明确的最少张数")
                RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.Controller, "NUM_CARDS_IN_DECK"), IntValue.Constant(minimum - 1))
            }
            else -> {
                position = 0
                return null
            }
        }
        if (position != comma) fail("自身费用条件含有未识别的修饰")
        val spell = CardTextGrammar(tokens.take(sentence) + tokens.last(), type).parse()
        val aura = AuraSyntax(self.copy(zones = setOf("HAND")), mapOf("COST" to adjustment), condition, activeZone = "HAND")
        return spell.copy(auras = spell.auras + aura)
    }

    private fun handCostAura(): AuraSyntax? {
        val start = position
        if (current.kind == YOU && tokens.getOrNull(position + 1)?.text in setOf("对手", "对手的")) position++
        val side = when {
            take(OPPONENT) || take(ENEMY) -> TextSideEnum.ENEMY
            take(FRIENDLY) -> TextSideEnum.FRIENDLY
            else -> {
                if (current.kind == BOTH_PLAYERS || current.kind == ALL) position++
                TextSideEnum.ANY
            }
        }
        if (position > start) take(OF)
        val filter = handCostFilter()
        take(OF)
        if (filter == null || !take(COST) || current.kind !in setOf(REDUCE, INCREASE)) {
            position = start
            return null
        }
        val adjustment = costChange()
        if (current.kind !in setOf(PERIOD, EOF)) fail("手牌费用光环含有未支持的费用限制或修饰")
        val cards = TargetSyntax(TargetTypeEnum.CARD, side, condition = filter, zones = setOf("HAND"))
        return AuraSyntax(cards, mapOf("COST" to adjustment))
    }

    private fun handCostFilter(): RuleCondition? {
        val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
        val school = if (race == null && current.kind == SCHOOL) spellSchool() else null
        val keyword = if (race != null || school != null) null else when (current.kind) {
            DEATHRATTLE, BATTLECRY, SPELL_POWER -> cardKeywordTags.getValue(tokens[position++].text)
            COMBO -> { position++; "COMBO" }
            OUTCAST -> { position++; "OUTCAST" }
            else -> null
        }
        val cardType = when {
            race != null -> { take(MINION); TargetTypeEnum.MINION }
            take(MINION) -> TargetTypeEnum.MINION
            take(SPELL) -> TargetTypeEnum.SPELL
            take(WEAPON) -> TargetTypeEnum.WEAPON
            take(LOCATION) -> TargetTypeEnum.LOCATION
            take(CARD) -> TargetTypeEnum.CARD
            else -> null
        }
        if (cardType == null || school != null && cardType != TargetTypeEnum.SPELL) return null
        val conditions = buildList {
            if (cardType != TargetTypeEnum.CARD) {
                take(CARD)
                add(RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", cardType.name))
            }
            race?.let { add(RuleCondition.HasRace(EntitySelector.Self, it)) }
            school?.let { add(RuleCondition.HasTag(EntitySelector.Self, "SPELL_SCHOOL", it.toString())) }
            keyword?.let { add(keywordCondition(it)) }
        }
        return if (conditions.isEmpty()) RuleCondition.Always else conditions.singleOrNull() ?: RuleCondition.All(conditions)
    }

    private fun nextCardCost(temporary: Boolean): EffectSyntax.NextCardCost? {
        val start = position
        if (!take(FRIENDLY) && !take(YOU)) return null
        val cast = takePhrase("所施放的") || takePhrase("施放的")
        if (!cast) takePhrase("使用的")
        if (current.text != "下") { position = start; return null }
        position++
        val uses = number()
        if (uses < 1 || current.text !in setOf("个", "张")) fail("限次费用需要明确的出牌张数")
        position++
        if (cast && current.kind != SPELL && current.kind != SCHOOL) fail("施放减费需要指定法术")
        val filter = handCostFilter() ?: fail("限次费用需要明确的手牌条件")
        take(OF)
        expect(COST)
        val adjustment = costChange()
        if (current.kind !in setOf(PERIOD, EOF)) fail("限次费用含有未支持的费用限制或修饰")
        return EffectSyntax.NextCardCost(filter, adjustment, uses, temporary)
    }

    private fun woundedAttackAura(): AuraSyntax {
        if (type != "MINION") fail("受伤光环需要随从来源")
        val enrage = take(ENRAGE)
        if (enrage) {
            expect(COLON)
        } else {
            val explicitSource = current.kind == SELF
            if (explicitSource && expect(SELF).text != "本随从") fail("受伤光环需要明确的来源随从")
            if (expect(DAMAGED).text != "受伤" || expect(WHEN).text != "时") fail("受伤光环需要持续条件")
            if (explicitSource) expect(COMMA)
            if (take(CANT_ATTACK)) {
                if (current.kind !in setOf(PERIOD, EOF)) fail("受伤攻击限制包含未识别的附加效果")
                return AuraSyntax(self, mapOf("CANT_ATTACK" to 1), woundedSource)
            }
        }
        if (take(FRIENDLY)) {
            expect(WEAPON)
            expect(POSSESS)
            return attackAura(equippedWeapon, woundedSource)
        }
        if (!enrage) expect(POSSESS)
        val modifiers = gain(self, temporary = false).toMutableList()
        if (current.kind == JOIN && current.text == "并" && tokens.getOrNull(position + 1)?.text == "具有") {
            position += 2
            modifiers += EffectSyntax.Keyword(self, expect(KEYWORD).text, false)
        }
        val stats = linkedMapOf<String, Int>()
        for (modifier in modifiers) {
            when (modifier) {
                is EffectSyntax.Buff -> modifier.stats.forEach { (tag, amount) -> stats[tag] = Math.addExact(stats[tag] ?: 0, amount) }
                is EffectSyntax.Keyword -> {
                    if (modifier.name !in setOf("风怒", "冲锋")) fail("受伤光环包含未支持的关键字")
                    stats[cardKeywordTags.getValue(modifier.name)] = 1
                }
                else -> fail("受伤光环包含未识别的效果")
            }
        }
        if (current.kind !in setOf(PERIOD, EOF)) fail("受伤光环包含未识别的附加效果")
        return AuraSyntax(self, stats, woundedSource)
    }

    private fun attackAura(recipient: TargetSyntax, condition: RuleCondition): AuraSyntax {
        expect(PLUS)
        val attack = number()
        expect(ATTACK)
        if (current.kind !in setOf(PERIOD, EOF)) fail("攻击力光环包含未识别的附加效果")
        return AuraSyntax(recipient, mapOf("ATK" to attack), condition)
    }

    private fun targetedSpellTrigger(): TriggerSyntax {
        val spellTarget = EntitySelector.SpellTarget
        val conditions = mutableListOf<RuleCondition>(
            RuleCondition.HasTag(spellTarget, "CARDTYPE", "MINION"),
            RuleCondition.InPlay(spellTarget)
        )
        if (expect(PREPOSITION).text != "对") fail("需要明确的施法目标")
        conditions += eventCondition(EntitySelector.EventSource, TextSideEnum.FRIENDLY, "SPELL", false)
        val targetsSelf = take(SELF)
        if (!targetsSelf) {
            if (current.kind == NUMBER) {
                if (number() != 1) fail("触发条件需要单个施法目标")
                measure("个")
            }
            if (current.kind == RACE) {
                conditions += RuleCondition.HasRace(spellTarget, minionRaces.getValue(tokens[position++].text))
                take(MINION)
            } else expect(MINION)
        }
        expect(CAST)
        if (current.kind == NUMBER) {
            if (number() != 1) fail("触发条件需要一次施法")
            measure("个")
        }
        expect(SPELL)
        if (targetsSelf) {
            if (type != "MINION") fail("目标为自身的施法触发需要随从")
            val unmatched = EntitySelector.Except(EntitySelector.Self, spellTarget)
            conditions += RuleCondition.LessThan(IntValue.Count(unmatched), IntValue.Constant(1))
        }
        if (current.kind == WHEN && expect(WHEN).text != "时") fail("需要施法时的触发条件")
        expect(COMMA)
        previous = TargetSyntax(TargetTypeEnum.SPELL_TARGET, condition = RuleCondition.InPlay(EntitySelector.Self))
        return TriggerSyntax("CARD_PLAYED", RuleCondition.All(conditions))
    }

    private fun trigger(): TriggerSyntax {
        tradedMinion = null
        triggerRace = null
        val whenever = current.kind == EVERY && current.text == "每当"
        val every = take(EVERY)
        if (!every && !take(WHEN_EVENT)) expect(AT)
        if (battlegrounds && whenever && current.number == 1 && tokens.getOrNull(position + 2)?.kind == FRIENDLY &&
            tokens.getOrNull(position + 3)?.kind in setOf(RACE, MINION) && tokens.getOrNull(position + 4)?.kind == GAIN &&
            tokens.getOrNull(position + 7)?.kind == BONUS_KEYWORD
        ) {
            expect(NUMBER)
            measure("个")
            expect(FRIENDLY)
            val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else {
                expect(MINION)
                null
            }
            expect(GAIN)
            if (number() != 1) fail("关键词触发需要逐个计数")
            measure("个")
            expect(BONUS_KEYWORD)
            take(WHEN)
            expect(COMMA)
            previous = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
            return TriggerSyntax("BONUS_KEYWORD_GAINED", eventCondition(EntitySelector.EventTarget, TextSideEnum.FRIENDLY, "MINION", false, race = race))
        }
        if (battlegrounds && type == "MINION" && take(BLOOD_GEM)) {
            if (expect(FROZEN_QUALIFIER).text != "被") fail("鲜血宝石触发需要明确的受益随从")
            expect(USED_ON)
            if (expect(SELF).text != "本随从" || expect(WHEN).text != "后") fail("需要鲜血宝石用于本随从后的时点")
            expect(COMMA)
            return TriggerSyntax("BLOOD_GEM_PLAYED", RuleCondition.SourceIsEventTarget)
        }
        if (battlegrounds && type == "MINION" && whenever && current.number == 1 &&
            tokens.getOrNull(position + 2)?.kind == MINION && tokens.getOrNull(position + 3)?.text == "被" &&
            tokens.getOrNull(position + 4)?.kind == CONSUME) {
            position++
            measure("个")
            expect(MINION)
            expect(FROZEN_QUALIFIER)
            expect(CONSUME)
            expect(COMMA)
            return TriggerSyntax("TAVERN_MINION_CONSUMED", RuleCondition.Always)
        }
        if (whenever && current.kind == HAVE && current.text == "有") position++
        if (!battlegrounds && whenever && current.number == 1 && tokens.getOrNull(position + 1)?.text == "张" &&
            tokens.getOrNull(position + 2)?.kind == SECRET
        ) {
            position += 3
            expect(CARD)
            if (expect(FROZEN_QUALIFIER).text != "被") fail("期望奥秘牌被使用")
            expect(PLAY)
            if (expect(WHEN).text != "时") fail("期望使用奥秘时的触发")
            expect(COMMA)
            previous = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
            return TriggerSyntax(
                "CARD_PLAYED", eventCondition(
                    EntitySelector.EventTarget, TextSideEnum.ANY,
                    "SPELL", false, setOf("奥秘")
                )
            )
        }
        val secret = position + if (tokens.getOrNull(position + 2)?.kind == FRIENDLY) 3 else 2
        if (current.number == 1 && tokens.getOrNull(position + 1)?.text == "个" &&
            tokens.getOrNull(secret)?.kind == SECRET && tokens.getOrNull(secret + 1)?.kind == REVEALED) {
            val friendly = secret == position + 3
            position = secret + 2
            if (expect(WHEN).text !in setOf("时", "后")) fail("奥秘揭示触发需要明确时点")
            expect(COMMA)
            val condition = if (friendly) eventCondition(EntitySelector.EventSource, TextSideEnum.FRIENDLY, "SPELL", false)
                else RuleCondition.Always
            return TriggerSyntax("SECRET_REVEALED", condition)
        }
        if (type == "MINION" && current.kind in setOf(SELF, SOURCE_CHARACTER) &&
            tokens.getOrNull(position + 1)?.kind == DAMAGE) {
            position += 2
            expect(DAMAGE_UNIT)
            take(WHEN)
            expect(COMMA)
            return TriggerSyntax("DAMAGED", RuleCondition.SourceIsEventSource)
        }
        if (current.kind == SELF) {
            position++
            val defending =
                type == "MINION" && (current.text == "被" || battlegrounds && current.kind == HURT) &&
                        tokens.getOrNull(position + 1)?.kind == ATTACK_ACTION
            if (defending) position++
            val event = when {
                take(HURT) -> { expect(DAMAGE_UNIT); "DAMAGED" }
                take(ATTACK_ACTION) -> "ATTACKED"
                take(HEALED) -> "HEALED"
                take(DEAD) -> "DIED"
                else -> fail("期望受伤、治疗、攻击或死亡事件")
            }
            if (event == "DAMAGED" && type == "MINION" && current.kind == JOIN && current.text in setOf("并", "并且")) {
                position++
                expect(ALIVE)
                if (!take(WHEN) && !whenever) fail("受到伤害并存活需要明确的触发时点")
                expect(COMMA)
                previous = self
                val condition = RuleCondition.All(listOf(RuleCondition.SourceIsEventTarget, RuleCondition.EventTargetSurvivedDamage))
                return TriggerSyntax(event, condition)
            }
            val timing = if (event == "ATTACKED") attackTiming(whenever) else null
            if (!take(WHEN) && current.kind != COMMA) fail("期望触发时点或效果分隔符")
            take(COMMA)
            if (type == "MINION") previous = self
            return TriggerSyntax(
                event,
                if (event == "ATTACKED" && !defending) RuleCondition.SourceIsEventSource else RuleCondition.SourceIsEventTarget,
                timing
            )
        }
        if (current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == OPPONENT) position++
        if (current.kind in setOf(YOU, OPPONENT) && tokens.getOrNull(position + 1)?.kind != TURN) {
            position++
            val side = if (tokens[position - 1].kind == YOU) TextSideEnum.FRIENDLY else TextSideEnum.ENEMY
            if (battlegrounds && whenever && side == TextSideEnum.FRIENDLY && current.text == "对") {
                return targetedSpellTrigger()
            }
            if (take(GAIN)) {
                expect(ARMOR)
                if (!take(WHEN) && !whenever) fail("获得护甲触发需要明确的时点")
                expect(COMMA)
                return TriggerSyntax("ARMOR_GAINED", eventCondition(EntitySelector.EventTarget, side, "HERO", false))
            }
            if (!battlegrounds && type == "WEAPON" && take(ATTACK_ACTION)) {
                val timing = attackTiming(whenever)
                expect(WHEN)
                expect(COMMA)
                previous = TargetSyntax(TargetTypeEnum.EVENT_SOURCE)
                return TriggerSyntax(
                    "ATTACKED",
                    eventCondition(EntitySelector.EventSource, side, "HERO", false),
                    timing
                )
            }
            if (take(TRADE)) {
                if (battlegrounds || side != TextSideEnum.FRIENDLY || !take(THIS_CARD) || expect(WHEN).text != "后")
                    fail("交易触发需要己方交易此牌后的时点")
                expect(COMMA)
                return TriggerSyntax("TRADED", RuleCondition.SourceIsEventTarget)
            }
            if (take(SELL)) {
                if (!battlegrounds || side != TextSideEnum.FRIENDLY || type != "MINION")
                    fail("出售触发需要己方酒馆随从")
                return soldMinionTrigger()
            }
            if (!battlegrounds && current.kind == PLAY && tokens.getOrNull(position + 1)?.kind == FRIENDLY &&
                tokens.getOrNull(position + 2)?.kind == HERO_POWER) {
                position += 3
                if (expect(WHEN).text != "后") fail("英雄技能触发需要结算后的时点")
                expect(COMMA)
                return TriggerSyntax("HERO_POWER_RESOLVED", eventCondition(EntitySelector.EventSource, side, "HERO_POWER", false))
            }
            val controllerPlaysCard = side == TextSideEnum.FRIENDLY && current.kind == PLAY
            val recruitSpellCast = battlegrounds && current.kind == CAST
            val event = when {
                battlegrounds && side == TextSideEnum.FRIENDLY && take(BUY) -> "TAVERN_CARD_BOUGHT"
                take(CAST) -> "CARD_PLAYED"
                take(PLAY) -> "CARD_PLAYED"
                take(SUMMON) -> "SUMMONED"
                take(DRAW) -> "DRAWN"
                take(DISCARD) -> "DISCARDED"
                else -> fail("期望使用、施放、召唤、抽牌或弃牌事件")
            }
            if (!battlegrounds && type == "MINION" && side == TextSideEnum.FRIENDLY && event == "DRAWN" && take(REFERRED_CARD)) {
                if (expect(WHEN).text != "时") fail("本牌抽到时的能力需要明确时点")
                expect(COMMA)
                return TriggerSyntax(event, RuleCondition.SourceIsEventTarget)
            }
            if (!(battlegrounds && event == "CARD_PLAYED" && current.kind == TAVERN_SPELL)) {
                val count = number()
                if (count != 1 || current.kind != MEASURE || current.text !in setOf("个", "张", "名", "只", "条")) {
                    fail("事件描述需要单张卡牌")
                }
                position++
            }
            val other = take(OTHER) || (event == "SUMMONED" && type == "MINION")
            val summonedStat = if (event == "SUMMONED" && type == "MINION" && current.kind in setOf(ATTACK, HEALTH)) {
                statFilter().also {
                    expect(OF)
                    if (current.kind != MINION) fail("召唤属性条件需要随从")
                }
            } else null
            val keywords = linkedSetOf<String>()
            take(HAVE)
            while (current.kind in setOf(KEYWORD, BATTLECRY, DEATHRATTLE, OVERLOAD)) {
                if (current.text !in cardKeywordTags) fail("事件关键字缺少筛选机制")
                keywords += tokens[position++].text
            }
            take(OF)
            val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
            var school: Int? = null
            val tavernCast = battlegrounds && event == "CARD_PLAYED" && current.kind == TAVERN_SPELL
            val cardType = when {
                race != null -> { take(MINION); "MINION" }
                event == "TAVERN_CARD_BOUGHT" && take(TAVERN_SPELL) -> "SPELL"
                tavernCast -> { expect(TAVERN_SPELL); "SPELL" }
                !battlegrounds && event == "CARD_PLAYED" && take(SECRET) -> {
                    keywords += "奥秘"
                    "SPELL"
                }
                event == "CARD_PLAYED" && current.kind == SCHOOL -> {
                    school = spellSchool()
                    expect(SPELL)
                    "SPELL"
                }
                take(SPELL) -> "SPELL"
                take(MINION) -> "MINION"
                current.kind == CARD -> null
                else -> fail("期望法术、随从或卡牌事件对象")
            }
            take(CARD)
            val resolvedEvent = when (event) {
                "TAVERN_CARD_BOUGHT" -> when {
                    whenever && (current.kind == COMMA || current.text == "时") -> "TAVERN_PURCHASE_PAID"
                    !whenever && current.text == "后" -> event
                    else -> fail("购买触发需要明确的时点")
                }
                "CARD_PLAYED" -> {
                    val after = current.kind == WHEN && current.text == "后"
                    when {
                        recruitSpellCast && after -> "TAVERN_SPELL_CAST"
                        recruitSpellCast -> "TAVERN_SPELL_CAST_STARTED"
                        after -> "CARD_RESOLVED"
                        else -> event
                    }
                }
                else -> event
            }
            if (!take(WHEN) && current.kind != COMMA) fail("期望触发时点或效果分隔符")
            take(COMMA)
            previous = TargetSyntax(if (recruitSpellCast) TargetTypeEnum.EVENT_SOURCE else TargetTypeEnum.EVENT_TARGET)
            if (resolvedEvent == "TAVERN_CARD_BOUGHT" && cardType == "MINION") tradedMinion = TargetTypeEnum.EVENT_TARGET
            if (battlegrounds && resolvedEvent in setOf("CARD_RESOLVED", "SUMMONED")) triggerRace = race
            val reference = if (recruitSpellCast) EntitySelector.EventSource else EntitySelector.EventTarget
            val condition = eventCondition(
                reference, side, cardType, other, keywords, race, school, stat = summonedStat,
                controller = if (resolvedEvent == "TAVERN_PURCHASE_PAID") IntValue.Tag(
                    EntitySelector.EventSource,
                    "PLAYER_ID"
                )
                else IntValue.Tag(reference, "CONTROLLER")
            )
            return TriggerSyntax(
                resolvedEvent,
                if (tavernCast) RuleCondition.All(listOf(RuleCondition.EventIsTavernSpell, condition)) else condition,
                triggeredByControllerPlay = controllerPlaysCard
            )
        }
        val endOfSubject = tokens.drop(position).indexOfFirst {
            it.kind in setOf(TURN, DEAD, HURT, HEALED, OVERHEAL, OVERHEALED, ATTACK_ACTION, EOF) ||
                    battlegrounds && it.kind in setOf(DAMAGE, LOSE)
        }
        val subjectEvent = tokens.getOrNull(position + endOfSubject)?.kind
        if (subjectEvent in setOf(DEAD, HURT, HEALED, OVERHEAL, OVERHEALED, ATTACK_ACTION, DAMAGE, LOSE)) {
            val subject = target(selectable = false, eventSubject = true)
            val defending = battlegrounds && subject.type == TargetTypeEnum.MINION && current.kind == HURT &&
                    tokens.getOrNull(position + 1)?.kind == ATTACK_ACTION
            if (defending) position++
            val event = when {
                take(LOSE) -> {
                    if (!battlegrounds || subject.type != TargetTypeEnum.MINION || expect(KEYWORD).text != "圣盾")
                        fail("酒馆关键词失去事件需要随从的圣盾")
                    "DIVINE_SHIELD_LOST"
                }
                take(DAMAGE) -> {
                    if (subject.type != TargetTypeEnum.MINION) fail("造成伤害的触发对象需要随从")
                    expect(DAMAGE_UNIT)
                    "DAMAGED"
                }
                take(DEAD) -> "DIED"
                take(HURT) -> { expect(DAMAGE_UNIT); "DAMAGED" }
                take(ATTACK_ACTION) -> "ATTACKED"
                take(HEALED) -> "HEALED"
                take(OVERHEALED) -> "OVERHEALED"
                current.text in setOf("被", "受到") -> {
                    position++
                    expect(OVERHEAL)
                    "OVERHEALED"
                }
                else -> fail("期望死亡、伤害、治疗或攻击事件")
            }
            val enemyAttacked = !battlegrounds && event == "ATTACKED" && subject == owner && takePhrase("一个敌人")
            val timing = if (event == "ATTACKED") attackTiming(whenever) else null
            if (!take(WHEN) && current.kind != COMMA) fail("期望触发时点或效果分隔符")
            take(COMMA)
            val sourceEvent = event == "ATTACKED" && !defending || subjectEvent == DAMAGE
            val reference = if (sourceEvent) EntitySelector.EventSource else EntitySelector.EventTarget
            previous =
                TargetSyntax(if (sourceEvent && !enemyAttacked) TargetTypeEnum.EVENT_SOURCE else TargetTypeEnum.EVENT_TARGET)
            val cardType = when (subject.type) {
                TargetTypeEnum.MINION -> "MINION"
                TargetTypeEnum.HERO -> "HERO"
                else -> null
            }
            if (subject.damaged || subject.mode == TargetModeEnum.RANDOM || subject.count != 1 ||
                subject.zones != setOf("PLAY") || subject.statFilters.isNotEmpty() || subject.frozen != null
            ) fail("事件对象修饰尚未支持")
            val condition =
                eventCondition(reference, subject.side, cardType, subject.other, subject.keywords, subject.race)
            if (battlegrounds && type == "MINION" && subject == owner && subjectEvent == HURT &&
                tokens.getOrNull(position - 2)?.text == "后") friendlyHeroDamageBody = position
            val attackCondition = if (enemyAttacked) RuleCondition.All(
                listOf(
                    condition,
                    eventCondition(EntitySelector.EventTarget, TextSideEnum.ENEMY, null, false)
                )
            ) else condition
            return TriggerSyntax(event, attackCondition, timing)
        }
        val side = when {
            take(FRIENDLY) -> TextSideEnum.FRIENDLY
            take(ENEMY) || take(OPPONENT) -> TextSideEnum.ENEMY
            take(EVERY) || every -> TextSideEnum.ANY
            current.kind == TURN -> TextSideEnum.ANY
            else -> fail("期望回合所属方或受到伤害的随从")
        }
        expect(TURN)
        val event = when {
            take(START) -> "TURN_STARTED"
            take(END) -> "TURN_ENDED"
            else -> fail("期望回合开始或结束")
        }
        expect(WHEN)
        take(COMMA)
        val condition = when (side) {
            TextSideEnum.FRIENDLY -> RuleCondition.ControllerTurn()
            TextSideEnum.ENEMY -> RuleCondition.ControllerTurn(false)
            TextSideEnum.ANY -> RuleCondition.Always
        }
        return TriggerSyntax(event, condition)
    }

    private fun attackTiming(whenever: Boolean): AttackTimingEnum = when {
        current.kind == WHEN && current.text == "后" -> AttackTimingEnum.AFTER
        current.kind == WHEN && current.text == "时" -> AttackTimingEnum.BEFORE
        whenever && current.kind == COMMA -> AttackTimingEnum.BEFORE
        else -> AttackTimingEnum.UNSPECIFIED
    }

    private fun consumeTavernMinion(consumer: TargetSyntax): EffectSyntax {
        expect(CONSUME)
        expect(IN_TAVERN)
        take(OF)
        val highestHealth = take(HEALTH)
        val count = if (highestHealth) {
            if (expect(COST_RANK).text != "最高") fail("按生命值吞食需要最高值")
            expect(OF)
            1
        } else {
            val count = number()
            if (count <= 0) fail("吞食随从数量必须为正数")
            measure("个")
            take(RANDOM)
            count
        }
        expect(MINION)
        val doubled = if (current.kind in setOf(PERIOD, EOF)) false else {
            if (!take(COMMA)) {
                if (current.text !in setOf("以", "并")) fail("吞食随从后需要明确获得的属性")
                position++
            }
            expect(GAIN)
            if (expect(REFERENCE).text != "其") fail("吞食增益需要取自被吞食的随从")
            val doubleStats = current.text == "双倍" && take(DOUBLE_STAT)
            expect(MINION_STATS)
            doubleStats
        }
        val consume = EffectSyntax.ConsumeTavernMinion(consumer, if (doubled) 2 else 1, highestHealth)
        return if (count == 1) consume else EffectSyntax.Repeat(count, consume)
    }

    private fun soldMinionTrigger(): TriggerSyntax {
        if (current.kind == SELF && current.text == "本随从") {
            position++
            expect(WHEN)
            expect(COMMA)
            tradedMinion = TargetTypeEnum.SELF
            return TriggerSyntax("MINION_SOLD", RuleCondition.SourceIsEventTarget)
        }
        if (number() != 1) fail("出售后触发需要一个随从")
        measure("个")
        val tier = if (take(TAVERN_TIER)) {
            val value = number()
            if (value < 1) fail("售出随从的等级必须为正数")
            expect(OF)
            value
        } else null
        val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
        if (race == null) expect(MINION) else take(MINION)
        if (expect(WHEN).text != "后") fail("需要在出售随从后触发")
        expect(COMMA)
        previous = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
        tradedMinion = TargetTypeEnum.EVENT_TARGET
        val sold = EntitySelector.EventTarget
        val condition = eventCondition(sold, TextSideEnum.FRIENDLY, "MINION", other = true, race = race,
            controller = IntValue.Tag(EntitySelector.EventSource, "PLAYER_ID"))
        return TriggerSyntax("MINION_SOLD", if (tier == null) condition else
            RuleCondition.All(listOf(condition, RuleCondition.HasTag(sold, "TECH_LEVEL", tier.toString()))))
    }

    private fun eventCondition(
        reference: EntitySelector, side: TextSideEnum, cardType: String?, other: Boolean,
        keywords: Set<String> = emptySet(), race: CardRaceEnum? = null, school: Int? = null,
        controller: IntValue = IntValue.Tag(reference, "CONTROLLER"),
        stat: StatFilterSyntax? = null,
    ): RuleCondition {
        val conditions = mutableListOf<RuleCondition>()
        if (cardType == "SPELL" && battlegrounds) {
            val spellTypes = listOf("SPELL", "BATTLEGROUND_SPELL")
            conditions += RuleCondition.Not(RuleCondition.All(spellTypes.map {
                RuleCondition.Not(RuleCondition.HasTag(reference, "CARDTYPE", it))
            }))
        } else if (cardType != null) conditions += RuleCondition.HasTag(reference, "CARDTYPE", cardType)
        keywords.forEach { conditions += keywordCondition(printedCardKeywordTags.getValue(it), reference) }
        if (side != TextSideEnum.ANY) {
            val equal =
                equalValues(controller, IntValue.Tag(EntitySelector.Self, "CONTROLLER"))
            conditions += if (side == TextSideEnum.FRIENDLY) equal else RuleCondition.Not(equal)
        }
        if (other) {
            val source =
                if (reference == EntitySelector.EventSource) RuleCondition.SourceIsEventSource else RuleCondition.SourceIsEventTarget
            conditions += RuleCondition.Not(source)
        }
        race?.let { conditions += RuleCondition.HasRace(reference, it) }
        school?.let { conditions += RuleCondition.HasTag(reference, "SPELL_SCHOOL", it.toString()) }
        stat?.let { conditions += statCondition(it, reference) }
        return when (conditions.size) {
            0 -> RuleCondition.Always
            1 -> conditions.single()
            else -> RuleCondition.All(conditions)
        }
    }

    private fun perBattlefieldCharacter(): EffectSyntax {
        expect(EVERY)
        expect(HAVE)
        if (number() != 1 || expect(MEASURE).text !in setOf("个", "条")) fail("每项效果需要按单个角色计算")
        val golden = take(GOLDEN)
        val prior = previous
        val priorMinion = previousMinion
        val group = target(selectable = false, allowQuantifiers = false)
        previous = prior
        previousMinion = priorMinion
        if (group.zones != setOf("PLAY") || group.type !in setOf(TargetTypeEnum.MINION, TargetTypeEnum.CHARACTER, TargetTypeEnum.HERO))
            fail("计数对象需要是场上的角色")
        val targets = if (golden) {
            if (!battlegrounds || group.type != TargetTypeEnum.MINION) fail("金色计数需要酒馆随从")
            group.copy(excludeDormantAndUntouchable = true, statFilters = group.statFilters + StatFilterSyntax("PREMIUM", StatComparisonEnum.EQUAL, 1))
        } else group.copy(excludeDormantAndUntouchable = true)
        expect(COMMA)
        if (current.kind == JOIN && current.text == "便") position++
        if (take(DRAW)) {
            val draw = draw(TextSideEnum.FRIENDLY).singleOrNull() as? EffectSyntax.Draw ?: fail("按场上角色计数需要固定张数的抽牌")
            return EffectSyntax.RepeatPerTarget(targets, draw)
        }
        if (battlegrounds && type == "SPELL" && current.kind == MAKE) return countedMinionBuff(IntValue.Count(selector(targets)))
        expect(GAIN)
        if (type != "MINION") fail("按场上角色数量获得属性需要随从来源")
        return when (val buff = gain(self, false).singleOrNull()) {
            is EffectSyntax.Buff -> gainStatsPerTarget(targets, buff)
            is EffectSyntax.ScriptStatBuff -> EffectSyntax.RepeatPerTarget(targets, buff)
            else -> fail("计数增益需要自身攻击力或生命值")
        }
    }

    private fun gainStatsPerTarget(targets: TargetSyntax, buff: EffectSyntax.Buff): EffectSyntax.GainStatsPerTarget {
        if (buff.stats.keys.any { it !in setOf("ATK", "HEALTH") }) fail("计数增益需要攻击力或生命值")
        return EffectSyntax.GainStatsPerTarget(targets, buff.stats["ATK"], buff.stats["HEALTH"])
    }

    private fun countedMinionBuff(count: IntValue): EffectSyntax.ScriptStatBuff {
        val buff = when (val effect = effect(false).singleOrNull()) {
            is EffectSyntax.ScriptStatBuff -> effect
            is EffectSyntax.Buff -> {
                if (effect.stats.keys.any { it !in setOf("ATK", "HEALTH") }) fail("计数增益需要随从属性")
                EffectSyntax.ScriptStatBuff(effect.target, effect.stats["ATK"]?.let(IntValue::Constant),
                    effect.stats["HEALTH"]?.let(IntValue::Constant), effect.temporary)
            }
            else -> fail("计数增益需要独立的随从属性效果")
        }
        if (buff.temporary || buff.target.type != TargetTypeEnum.MINION || buff.target.zones != setOf("PLAY") ||
            buff.target.mode == TargetModeEnum.RANDOM || current.kind !in setOf(PERIOD, EOF)) fail("计数增益需要明确的战场随从")
        return buff.copy(multiplier = count)
    }

    private fun sequence(stopAtPeriod: Boolean = false, stopAtChoice: Boolean = false): List<EffectSyntax> {
        val effects = mutableListOf<EffectSyntax>()
        var temporary = false
        var clauseStart = 0
        while (current.kind != EOF && current.kind !in setOf(
                BATTLECRY,
                COMBAT_START,
                COMBO,
                OUTCAST,
                FINALE, RALLY,
                DEATHRATTLE,
                INSPIRE,
                OVERHEAL,
                SPELLBURST,
                FRENZY,
                OVERLOAD,
                WHEN_EVENT,
                ALTERNATIVE, IF_DISCARD_SELF
            )
        ) {
            if (current.kind == AT && !startsRecruitDelay() || startsHeroPowerLimit()) break
            if (stopAtChoice && current.kind in setOf(SEMICOLON, OR)) break
            if (!battlegrounds && effects.isEmpty() && !temporary && abilityKind == "deathrattle" && current.text == "再" &&
                (takePhrase("再次召唤本随从") || takePhrase("再次召唤该随从"))
            ) {
                if (current.kind !in setOf(PERIOD, EOF)) fail("再次召唤的亡语需要完整句末")
                effects += EffectSyntax.ResummonBearer
                continue
            }
            if (current.kind == SEMICOLON && tokens.getOrNull(position + 1)?.kind == COMBO) {
                position++
                break
            }
            if (take(WARBAND)) {
                if (!battlegrounds || type !in setOf("SPELL", "MINION") || temporary) fail("战队关键词计数需要酒馆效果")
                expect(EVERY)
                expect(HAVE)
                if (number() != 1) fail("每种不同的额外关键词只计一次")
                measure("个")
                expect(DIFFERENT)
                expect(BONUS_KEYWORD)
                expect(COMMA)
                if (take(REPEAT)) {
                    val repeated = effects.toList()
                    val buff = repeated.singleOrNull()
                    val stats = if (buff is EffectSyntax.RepeatEffects) buff.effects.singleOrNull() else buff
                    if (stats !is EffectSyntax.ScriptStatBuff || stats.temporary ||
                        number() != 1) fail("按战队关键词重复需要紧接一个随从属性效果")
                    expect(TIMES)
                    if (current.kind !in setOf(PERIOD, EOF)) fail("重复次数后需要完整句末")
                    effects += EffectSyntax.RepeatEffects(IntValue.WarbandBonusKeywordCount, repeated)
                } else effects += countedMinionBuff(IntValue.WarbandBonusKeywordCount)
                continue
            }
            if (current.kind == EVERY || current.kind == BOARD) {
                val boardPrefix = current.kind == BOARD && tokens.getOrNull(position + 1)?.text == "上"
                val everyIndex = position + if (boardPrefix) 2 else 0
                if (tokens.getOrNull(everyIndex)?.text == "每" && tokens.getOrNull(everyIndex + 1)?.text == "有") {
                    if (temporary) fail("计数效果的临时持续时间尚未支持")
                    position = everyIndex
                    effects += perBattlefieldCharacter()
                    continue
                }
                if (current.kind == EVERY) break
            }
            val restriction = temporaryHeroAttackRestriction(effects.lastOrNull())
            if (restriction != null) {
                effects += restriction
                continue
            }
            if (position == friendlyHeroDamageBody && !temporary && takePhrase("回溯该伤害")) {
                effects += EffectSyntax.RewindHeroDamage
                continue
            }
            if (abilityEvent == "DAMAGED" && effects.isEmpty() && !temporary && current.kind == GAIN &&
                tokens.getOrNull(position + 1)?.kind == SAME_AMOUNT) {
                position += 2
                expect(OF)
                expect(ARMOR)
                effects += EffectSyntax.Armor(AmountSyntax.EventAmount)
                continue
            }
            if (current.kind == TRIGGER && tokens.getOrNull(position + 1)?.kind == NUMBER &&
                tokens.getOrNull(position + 2)?.kind == TIMES) {
                if (tokens.getOrNull(position - 1)?.kind != COMMA) fail("触发次数需要紧接前置效果")
                val clause = effects.subList(clauseStart, effects.size).toList()
                if (battlegrounds && clause.isNotEmpty()) {
                    position++
                    val count = number()
                    expect(TIMES)
                    if (count <= 0) fail("触发次数必须为正数")
                    effects.subList(clauseStart, effects.size).clear()
                    effects += EffectSyntax.RepeatEffects(IntValue.Constant(count), clause)
                    continue
                }
                val repeated = effects.singleOrNull() ?: fail("触发次数需要唯一的前置效果")
                if (repeated !is EffectSyntax.Damage && !(battlegrounds && repeated is EffectSyntax.ScriptStatBuff))
                    fail("触发次数需要伤害或酒馆属性增益")
                position++
                val count = number()
                expect(TIMES)
                if (count <= 0) fail("触发次数必须为正数")
                effects.clear()
                effects += EffectSyntax.Repeat(count, repeated)
                continue
            }
            when (current.kind) {
                PERIOD -> {
                    if (stopAtPeriod) break
                    position++
                    if (type == "SPELL" && current.kind == WHEN_EVENT && takePhrase("当该随从死亡时，召唤")) {
                        val bearer = previous
                        if (bearer?.type != TargetTypeEnum.MINION || bearer.mode != TargetModeEnum.CHOSEN ||
                            bearer.zones != setOf("PLAY") || effects.none { it is EffectSyntax.Buff && it.target == bearer }
                        )
                            fail("死亡召唤需要前文明确获得增益的战场随从")
                        val mount = summon() as? EffectSyntax.Summon ?: fail("死亡召唤需要明确的随从名称")
                        if (mount.count != 1 || mount.diesAtTurnEnd) fail("坐骑亡语需要召唤一个具名随从")
                        effects += EffectSyntax.GrantDeathrattle(
                            bearer,
                            listOf(mount.copy(minion = mount.minion.copy(mount = true)))
                        )
                    }
                    temporary = false
                    clauseStart = effects.size
                    if (current.kind == EVERY && tokens.getOrNull(position + 1)?.kind == DESTROY &&
                        effects.lastOrNull().let { it is EffectSyntax.Damage || it is EffectSyntax.Destroy }) {
                        val previousEffect = effects.removeAt(effects.lastIndex)
                        val hit = previousEffect as? EffectSyntax.Damage
                        val targets = hit?.target ?: (previousEffect as EffectSyntax.Destroy).target
                        if (targets.type != TargetTypeEnum.MINION || targets.mode != TargetModeEnum.ALL ||
                            hit != null && type != "SPELL") fail("按消灭数量获得护甲需要群体随从摧毁或法术伤害")
                        expect(EVERY)
                        expect(DESTROY)
                        if (number() != 1) fail("按单个消灭的随从获得护甲")
                        measure("个")
                        expect(MINION)
                        expect(COMMA)
                        expect(GAIN)
                        val armor = number()
                        measure("点")
                        expect(ARMOR)
                        effects += EffectSyntax.ArmorForKills(targets, hit?.amount, armor)
                    }
                }
                JOIN, COMMA -> {
                    if ((current.kind == COMMA || current.text in setOf("和", "与", "以及", "并且")) &&
                        effects.lastOrNull() is EffectSyntax.DrawFiltered &&
                        tokens.getOrNull(position - 1)?.kind == CARD &&
                        tokens.getOrNull(position + 1)?.kind == NUMBER && tokens.getOrNull(position + 2)?.text == "张") {
                        val side = (effects.last() as EffectSyntax.DrawFiltered).side
                        position++
                        val nextDraw = draw(side).singleOrNull()
                        if (nextDraw !is EffectSyntax.DrawFiltered) fail("连续筛选抽牌的每项必须为单张筛选")
                        effects += nextDraw
                    } else position++
                }
                TEMPORARY -> { position++; temporary = true }
                REPEAT -> {
                    position++
                    take(THIS_EFFECT)
                    val repeated = effects.singleOrNull() ?: fail("重复效果需要唯一的前置效果")
                    if (take(COMMA)) {
                        expect(UNTIL)
                        expect(ANY_ONE)
                        expect(MINION)
                        expect(DEAD)
                        if (repeated !is EffectSyntax.Damage || repeated.target.type != TargetTypeEnum.MINION ||
                            repeated.target.mode == TargetModeEnum.CHOSEN) fail("直到死亡需要自动选择随从的伤害效果")
                        effects.clear()
                        effects += EffectSyntax.DamageUntilDeath(repeated)
                    } else {
                        val count = number()
                        expect(TIMES)
                        effects += EffectSyntax.Repeat(count, repeated)
                    }
                }
                IF -> {
                    position++
                    if (!battlegrounds && current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == DECK) {
                        noMinionsInDeck()
                        expect(COMMA)
                        val again = current.text == "再" && take(JOIN)
                        val extra = if (again) {
                            expect(SUMMON)
                            val previous = effects.lastOrNull() as? EffectSyntax.Summon ?: fail("再次召唤需要前文明确的随从")
                            val count = number()
                            measure("个")
                            if (count <= 0 || previous.diesAtTurnEnd) fail("再次召唤需要明确的数量和持续时间")
                            previous.copy(count = count)
                        } else effect(temporary).singleOrNull() ?: fail("无随从牌库的条件句需要单个效果")
                        if (current.kind !in setOf(PERIOD, EOF)) fail("无随从牌库的条件效果缺少完整句末")
                        val recipients = when {
                            extra is EffectSyntax.Summon && extra.side == TextSideEnum.FRIENDLY ||
                                    extra is EffectSyntax.SummonRandomMinion -> friendlyBoardHasRoom()
                            extra is EffectSyntax.Buff && extra.target == TargetSyntax(
                                TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, zones = setOf("HAND")
                            ) -> presenceCondition(extra.target)
                            else -> fail("无随从牌库的条件效果需要己方召唤或手牌随从增益")
                        }
                        effects += EffectSyntax.NoMinionsInDeckConditional(recipients, extra)
                        continue
                    }
                    if (current.kind == HAVE && current.text == "有") {
                        position++
                        effects += battlefieldPresence(stopAtChoice)
                        continue
                    }
                    if (battlegrounds && abilityEvent == "TURN_STARTED" && effects.lastOrNull() is EffectSyntax.GainGold &&
                        current.kind == YOU && tokens.getOrNull(position + 1)?.kind == CONTROLS &&
                        tokens.getOrNull(position + 2)?.kind == AT_LEAST) {
                        position += 3
                        val minimum = number()
                        if (minimum < 1) fail("控制数量必须为正数")
                        measure("个")
                        val race = minionRaces.getValue(expect(RACE).text)
                        take(MINION)
                        expect(COMMA)
                        if (expect(JOIN).text != "再") fail("条件奖励需要明确的再次获得")
                        expect(GAIN)
                        val amount = number()
                        measure("枚")
                        val target = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, race = race,
                            excludeDormantAndUntouchable = true)
                        effects += EffectSyntax.CountConditional(target, minimum, false,
                            listOf(EffectSyntax.GainGold(IntValue.Constant(amount))))
                        continue
                    }
                    if (battlegrounds && current.kind == YOU && tokens.getOrNull(position + 1)?.kind == HAVE &&
                        tokens.getOrNull(position + 2)?.kind == UNSPENT_GOLD) {
                        position += 3
                        expect(COMMA)
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("未花费铸币条件缺少效果")
                        effects += EffectSyntax.TavernGoldConditional(body)
                        continue
                    }
                    if (current.kind == YOU && tokens.getOrNull(position + 1)?.kind == TEMPORARY &&
                        tokens.getOrNull(position + 2)?.kind == GAINED_EARLIER && tokens.getOrNull(position + 3)?.kind == ARMOR) {
                        val base = effects.lastOrNull() as? EffectSyntax.Damage ?: fail("使用护甲条件替换前需要伤害效果")
                        if (base.target.type != TargetTypeEnum.MINION || base.target.mode != TargetModeEnum.CHOSEN)
                            fail("护甲条件的消灭替换需要单个随从目标")
                        position += 4
                        expect(COMMA)
                        expect(INSTEAD)
                        expect(DESTROY)
                        if (expect(SELF).text != "该随从") fail("消灭效果必须指向原伤害目标")
                        effects[effects.lastIndex] = EffectSyntax.ArmorHistoryConditional(true, listOf(EffectSyntax.Destroy(base.target)), listOf(base))
                        continue
                    }
                    if (temporary && current.kind == FRIENDLY && current.text == "你的" &&
                        tokens.getOrNull(position + 1)?.kind == ARMOR && tokens.getOrNull(position + 2)?.kind == CHANGED) {
                        position += 3
                        expect(COMMA)
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("本回合护甲变化条件缺少效果")
                        effects += EffectSyntax.ArmorHistoryConditional(false, body)
                        temporary = false
                        continue
                    }
                    if (take(HAS_WEAPON)) {
                        expect(COMMA)
                        previous = equippedWeapon
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("装备武器条件缺少效果")
                        effects += EffectSyntax.PresenceConditional(equippedWeapon, false, body)
                        continue
                    }
                    if (take(CURRENT_TURN_IS)) {
                        val ownTurn = when {
                            current.kind == FRIENDLY && current.text == "你的" -> { position++; true }
                            take(YOU) -> { expect(ENEMY); false }
                            else -> fail("期望当前回合所属方")
                        }
                        expect(TURN)
                        expect(COMMA)
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("条件缺少效果")
                        effects += EffectSyntax.TurnConditional(ownTurn, body)
                        continue
                    }
                    if (current.kind == FRIENDLY && current.text == "你的" &&
                        tokens.getOrNull(position + 1)?.kind in setOf(ARMOR, HERO)) {
                        position++
                        val filter = if (take(HERO)) {
                            expect(HAVE)
                            expect(ARMOR)
                            StatFilterSyntax("ARMOR", StatComparisonEnum.GREATER, 0)
                        } else statFilter()
                        expect(COMMA)
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("条件缺少效果")
                        effects += EffectSyntax.StatConditional(owner, filter, body)
                        continue
                    }
                    if (current.kind == FRIENDLY && current.text == "你的" && tokens.getOrNull(position + 1)?.kind == HAND) {
                        position++
                        expect(HAND)
                        expect(IN)
                        expect(HAVE)
                        val cards = mutableListOf(handCardFilter())
                        while (current.kind == JOIN && current.text in setOf("和", "与")) {
                            position++
                            cards += handCardFilter()
                        }
                        expect(COMMA)
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("条件缺少效果")
                        effects += EffectSyntax.HandPresenceConditional(cards, body)
                        continue
                    }
                    if ((current.kind in setOf(YOU, OPPONENT) || current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == OPPONENT) &&
                        tokens.drop(position).takeWhile { it.kind !in setOf(COMMA, EOF) }.none { it.kind == RACE }) {
                        effects += countConditional(stopAtChoice)
                        continue
                    }
                    if (current.kind in setOf(YOU, OPPONENT)) {
                        val side = if (take(YOU)) TextSideEnum.FRIENDLY else { expect(OPPONENT); TextSideEnum.ENEMY }
                        val absent = take(NO_CONTROL)
                        if (!absent) expect(CONTROLS)
                        val other: Boolean
                        val race: club.xiaojiawei.hs.api.CardRaceEnum?
                        if (absent) {
                            if (side != TextSideEnum.FRIENDLY) fail("无其他随从条件需要友方控制者")
                            expect(OTHER)
                            expect(MINION)
                            other = true
                            race = null
                        } else {
                            other = take(OTHER)
                            if (!other && !take(ANY) && current.kind == NUMBER) {
                                if (number() != 1) fail("种族在场条件需要单个存在量词")
                                expect(MEASURE)
                            }
                            race = minionRaces[expect(RACE).text] ?: fail("期望随从种族")
                        }
                        expect(COMMA)
                        val presence = TargetSyntax(TargetTypeEnum.MINION, side, other = other, race = race)
                        if (current.kind == JOIN && current.text in setOf("则", "便")) position++
                        if (take(INSTEAD)) {
                            val base = effects.singleOrNull() as? EffectSyntax.Damage
                            if (type != "SPELL" || race == null || absent || base == null ||
                                base.target.mode != TargetModeEnum.CHOSEN || base.amount !is AmountSyntax.Constant
                            ) fail("伤害替换需要明确的种族在场条件和一个已有的单体法术伤害")
                            expect(DAMAGE)
                            val replacement = number()
                            measure("点")
                            expect(DAMAGE_UNIT)
                            if (current.kind !in setOf(PERIOD, EOF)) fail("条件伤害替换后需要完整句末")
                            effects[0] = EffectSyntax.DamageIfPresent(
                                presence.copy(excludeDormantAndUntouchable = true), base, replacement
                            )
                            continue
                        }
                        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                        if (body.isEmpty()) fail("条件缺少效果")
                        effects += EffectSyntax.PresenceConditional(presence, absent, body)
                        continue
                    }
                    val refersToPrevious = current.kind == REFERENCE || current.kind == SELF && current.text == "该随从"
                    val target = target()
                    if (take(IS)) {
                        if (take(FRIENDLY)) {
                            val base = effects.singleOrNull() as? EffectSyntax.Damage
                            if (!refersToPrevious || type != "SPELL" || target.mode != TargetModeEnum.CHOSEN || target.type != TargetTypeEnum.MINION ||
                                base == null || base.target != target) fail("友方种族替换需要前文对指定随从的伤害")
                            val race = minionRaces.getValue(expect(RACE).text)
                            expect(COMMA)
                            if (current.kind == JOIN && current.text == "则") position++
                            expect(INSTEAD)
                            expect(MAKE)
                            if (expect(REFERENCE).text !in setOf("其", "它")) fail("增益必须指向原伤害目标")
                            expect(GAIN)
                            val buff = gain(target, temporary).singleOrNull() as? EffectSyntax.Buff
                                ?: fail("替换伤害的效果需要明确的随从属性增益")
                            if (current.kind !in setOf(PERIOD, EOF)) fail("替换伤害的效果需要完整句末")
                            effects[0] = EffectSyntax.RaceConditional(target, race, listOf(buff), friendlyOnly = true, otherwise = listOf(base))
                            continue
                        }
                        val buffed = when (val last = effects.lastOrNull()) {
                            is EffectSyntax.Buff -> last.target
                            is EffectSyntax.ScriptStatBuff -> last.target
                            else -> null
                        }
                        if (target != buffed || target.mode != TargetModeEnum.CHOSEN || target.type != TargetTypeEnum.MINION)
                            fail("种族条件需要前文明确获得增益的指定随从")
                        val race = minionRaces.getValue(expect(RACE).text)
                        expect(COMMA)
                        if (current.kind == WILL && current.text == "还会" || current.kind == JOIN && current.text == "则") position++
                        val bonus = if (take(GAIN)) gain(target, temporary) else effect(temporary)
                        if (current.kind !in setOf(PERIOD, EOF) || bonus.any {
                            when (it) {
                                is EffectSyntax.Draw, is EffectSyntax.GainRandomCard -> false
                                is EffectSyntax.Buff -> it.target != target
                                is EffectSyntax.Keyword -> it.target != target
                                is EffectSyntax.UntilNextRecruit -> it.effects.any { buff ->
                                    buff !is EffectSyntax.Keyword || buff.target != target
                                }
                                is EffectSyntax.CopyTarget -> it.target != target
                                else -> true
                            }
                        }) fail("种族条件需要同一目标的增益、复制、抽牌或随机获取手牌效果")
                        effects += EffectSyntax.RaceConditional(target, race, bonus)
                        continue
                    }
                    if (target.zones != setOf("PLAY")) fail("存活和死亡条件需要战场目标")
                    val alive = when {
                        take(ALIVE) -> true
                        take(DEAD) -> false
                        else -> fail("期望存活或死亡条件")
                    }
                    expect(COMMA)
                    val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
                    if (body.isEmpty()) fail("条件缺少效果")
                    effects += EffectSyntax.Conditional(target, alive, body)
                }
                else -> effects += effect(temporary, effects.lastOrNull())
            }
        }
        for ((index, copy) in effects.withIndex()) if (copy is EffectSyntax.CopyTarget) {
            if (index == 0 && abilityEvent in setOf("ATTACK_DECLARED", "CARD_RESOLVED") && copy.target.type == TargetTypeEnum.EVENT_TARGET) continue
            val source = when (val preceding = effects.getOrNull(index - 1)) {
                is EffectSyntax.Select -> preceding.target
                is EffectSyntax.Buff -> preceding.target
                is EffectSyntax.Silence -> preceding.target
                is EffectSyntax.Evolve -> preceding.target
                else -> null
            }
            if (copy.target != source) fail("复制需要紧接对同一随从的选择、增益、沉默或按费用变形")
        }
        return effects
    }

    private fun temporaryHeroAttackRestriction(preceding: EffectSyntax?): EffectSyntax.Buff? {
        val referenced = current.kind == SELF && current.text == "该随从"
        val start = if (referenced) position + 1 else position
        if (tokens.getOrNull(start)?.kind != TEMPORARY || tokens.getOrNull(start + 1)?.kind != CANT_ATTACK) return null
        position = start + 2
        expect(HERO)
        if (current.kind !in setOf(PERIOD, EOF)) fail("临时攻击限制需要完整句末")
        val recipient = when (preceding) {
            is EffectSyntax.Buff -> preceding.target
            is EffectSyntax.Keyword -> preceding.target
            is EffectSyntax.SetStat -> preceding.target
            null -> if (!referenced && type == "MINION" && abilityKind == "battlecry" && previous == null) self
            else fail("临时攻击限制缺少明确的随从目标")

            else -> fail("临时攻击限制缺少紧邻的随从增益或赋值目标")
        }
        if (recipient != self && (recipient.type != TargetTypeEnum.MINION || recipient.mode != TargetModeEnum.CHOSEN ||
                    recipient.zones != setOf("PLAY"))
        ) fail("临时攻击限制需要来源随从或一个选中的战场随从")
        return EffectSyntax.Buff(recipient, mapOf("CANT_ATTACK_HEROES" to 1), temporary = true)
    }

    private fun battlefieldPresence(stopAtChoice: Boolean): EffectSyntax {
        val prior = previous
        val priorMinion = previousMinion
        val group = target(selectable = false, allowQuantifiers = false)
        if (group.type !in setOf(TargetTypeEnum.MINION, TargetTypeEnum.CHARACTER, TargetTypeEnum.HERO) ||
            group.zones != setOf("PLAY")) fail("在场条件需要战场上的角色")
        val qualified = when {
            current.kind == FROZEN_QUALIFIER -> {
                val frozen = tokens[position++].text !in setOf("未被", "没有被")
                expect(FREEZE)
                group.copy(frozen = frozen)
            }
            take(DAMAGED) -> group.copy(damaged = true)
            take(POSSESS) -> {
                val keyword = current.text
                if (keyword !in cardKeywordTags) fail("在场条件缺少可判断的关键字")
                position++
                group.copy(keywords = group.keywords + keyword)
            }
            else -> group
        }
        previous = prior
        previousMinion = priorMinion
        return EffectSyntax.PresenceConditional(qualified.copy(excludeDormantAndUntouchable = true), false,
            countConditionBody(stopAtChoice))
    }

    private fun countConditional(stopAtChoice: Boolean): EffectSyntax {
        val side = if (take(YOU)) TextSideEnum.FRIENDLY else {
            take(FRIENDLY)
            expect(OPPONENT)
            TextSideEnum.ENEMY
        }
        if (current.kind == NONE && (tokens.getOrNull(position + 1)?.kind == HAND ||
            tokens.getOrNull(position + 1)?.kind == OTHER && tokens.getOrNull(position + 2)?.kind == HAND)) {
            position++
            take(OTHER)
            expect(HAND)
            return EffectSyntax.EmptyHandConditional(side, countConditionBody(stopAtChoice))
        }
        if (current.kind == CONTROLS && (tokens.getOrNull(position + 1)?.kind == SECRET ||
                    tokens.getOrNull(position + 3)?.kind == SECRET)) {
            position++
            if (current.kind != SECRET) {
                if (number() != 1) fail("奥秘存在条件需要单个存在量词")
                measure("个")
            }
            expect(SECRET)
            val secrets = TargetSyntax(TargetTypeEnum.SECRET, side, zones = setOf("SECRET"))
            return EffectSyntax.PresenceConditional(secrets, false, countConditionBody(stopAtChoice))
        }
        val negated = take(NO_CONTROL) || take(NONE)
        if (negated) take(CONTROLS)
        else if (!take(CONTROLS) && !take(POSSESS) && !take(HAVE)) fail("期望控制、拥有或有")
        val atLeast = take(AT_LEAST)
        val any = take(ANY)
        val minimum = if (current.kind == NUMBER) {
            if (any || negated) fail("任何或没有条件不能同时指定数量")
            val value = number()
            if (current.kind != MEASURE || current.text !in setOf("个", "名", "位")) fail("期望随从数量单位")
            position++
            if (value <= 0) fail("数量条件需要正数或没有")
            take(OR_MORE)
            value
        } else {
            if (atLeast) fail("至少条件缺少数量")
            1
        }
        val prior = previous
        val priorMinion = previousMinion
        val target = target(selectable = false, allowQuantifiers = false)
        if (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY") ||
            target.side !in setOf(TextSideEnum.ANY, side)) fail("控制数量条件需要同侧的场上随从")
        previous = prior
        previousMinion = priorMinion
        return EffectSyntax.CountConditional(target.copy(side = side, excludeDormantAndUntouchable = true),
            minimum, negated, countConditionBody(stopAtChoice))
    }

    private fun countConditionBody(stopAtChoice: Boolean): List<EffectSyntax> {
        if (!take(COMMA) && !(current.kind == JOIN && current.text in setOf("则", "便"))) fail("数量条件后需要逗号、则或便")
        val body = sequence(stopAtPeriod = true, stopAtChoice = stopAtChoice)
        if (body.isEmpty()) fail("条件缺少效果")
        return body
    }

    private fun effect(temporary: Boolean, priorEffect: EffectSyntax? = null): List<EffectSyntax> {
        if (battlegrounds && type == "SPELL" && temporary && current.kind == FRIENDLY &&
            tokens.getOrNull(position + 1)?.kind == BATTLECRY) {
            position += 2
            expect(EXTRA)
            expect(TRIGGER)
            val count = number()
            expect(TIMES)
            if (count < 1) fail("额外战吼次数必须为正数")
            return listOf(EffectSyntax.Buff(TargetSyntax(TargetTypeEnum.CONTROLLER),
                mapOf("EXTRA_BATTLECRIES_ADDITIONAL" to count), temporary = true))
        }
        if (!battlegrounds && !temporary && type == "MINION" && abilityEvent == "TURN_STARTED" && take(TRANSFORM)) {
            if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.kind == MEASURE) {
                if (number() != 1 || current.text !in setOf("个", "只", "条")) fail("自身变形需要单个随从形态")
                position++
            }
            val form = cardReference()
            if (form.requiresRelatedCard) fail("回合开始时变形需要具名随从形态")
            val source = self.copy(condition = RuleCondition.InPlay(EntitySelector.Self))
            return listOf(EffectSyntax.Transform(source, form))
        }
        if (!battlegrounds) {
            nextCardCost(temporary)?.let { return listOf(it) }
            cardCostReduction(temporary)?.let { return listOf(it) }
        }
        if (type == "WEAPON" && (current.kind == LOSE || current.kind == THIS_WEAPON)) {
            take(THIS_WEAPON)
            return listOf(loseWeaponDurability(self, temporary))
        }
        if (battlegrounds && type == "SPELL" && !temporary && take(TAVERN_REFRESH)) {
            expect(TAVERN)
            expect(COMMA)
            expect(MAKE)
            if (expect(GROUP_REFERENCE).text != "其中") fail("额外商品必须加入本次刷新的酒馆")
            expect(EXTRA)
            if (expect(ADD_TO_HAND).text != "加入") fail("额外商品必须加入酒馆")
            val count = number()
            measure("张")
            expect(TAVERN_SPELL)
            expect(CARD)
            expect(COMMA)
            expect(REFERENCE)
            expect(GOLD_COST)
            expect(REDUCE)
            val parenthesized = take(OPEN_PAREN)
            val discount = number()
            if (parenthesized) expect(CLOSE_PAREN)
            measure("枚")
            if (count <= 0 || discount <= 0) fail("额外酒馆法术的数量和减费必须为正数")
            return listOf(EffectSyntax.RefreshTavern(count, discount))
        }
        if (battlegrounds && type == "MINION" && current.text == "本随从" && tokens.getOrNull(position + 1)?.text == "对") {
            position += 2
            val recipients = target()
            return listOf(playBloodGems(recipients, temporary))
        }
        val durationFirst = current.kind == THIS_GAME && tokens.getOrNull(position + 1)?.kind == COMMA
        val subject = if (durationFirst) position + 2 else position
        if (battlegrounds && (durationFirst && tokens.getOrNull(subject)?.kind == IN_TAVERN ||
                    current.kind == MAKE && tokens.getOrNull(position + 1)?.kind == IN_TAVERN)) {
            var index = if (durationFirst) subject + 1 else position + 2
            if (tokens.getOrNull(index)?.kind == OF) index++
            val race = tokens.getOrNull(index)?.takeIf { it.kind == RACE }?.let { minionRaces.getValue(it.text) }
            if (race != null) index++
            val minion = tokens.getOrNull(index)?.kind == MINION
            if (minion) index++
            if ((race != null || minion) && (durationFirst || tokens.getOrNull(index)?.kind == THIS_GAME)) {
                if (temporary) fail("整局酒馆增益不能具有临时持续时间")
                position = if (durationFirst) index else index + 1
                if (!take(GAIN)) expect(POSSESS)
                val (attack, health) = statIncrease()
                return listOf(EffectSyntax.IncreaseTavernMinionStats(race, attack, health))
            }
        }
        if (battlegrounds && tokens.getOrNull(subject)?.kind == FRIENDLY && tokens.getOrNull(subject + 1)?.kind == TAVERN_SPELL &&
            (durationFirst || tokens.getOrNull(subject + 2)?.kind == THIS_GAME)) {
            if (temporary) fail("酒馆法术的整局加成不能仅限本回合")
            position = subject + 2
            if (!durationFirst) expect(THIS_GAME)
            expect(MAKE)
            expect(MINION)
            expect(EXTRA)
            expect(GAIN)
            val (attack, health) = statIncrease()
            return listOf(EffectSyntax.IncreaseTavernSpellStats(attack, health))
        }
        if (battlegrounds && (current.kind == THIS_GAME || current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == BLOOD_GEM)) {
            if (temporary) fail("鲜血宝石的整局加成不能仅限本回合")
            val durationFirst = take(THIS_GAME)
            if (durationFirst) take(COMMA)
            expect(FRIENDLY)
            expect(BLOOD_GEM)
            if (!durationFirst) {
                take(WILL)
                expect(THIS_GAME)
            }
            take(WILL)
            if (take(MAKE)) expect(MINION)
            expect(EXTRA)
            expect(GAIN)
            return listOf(bloodGemBonus())
        }
        if (startsRecruitDelay()) {
            if (temporary) fail("延后发放的铸币需要明确的招募回合")
            val delay = if (take(NEXT_TURN)) 1 else {
                take(AT)
                val turns = number()
                if (turns <= 0) fail("招募回合数必须大于零")
                expect(TURN)
                expect(WHEN)
                turns
            }
            take(COMMA)
            expect(GAIN)
            val amount = scriptStatValue()
            if (current.text == "枚") measure("枚")
            expect(GOLD)
            return listOf(EffectSyntax.GainGold(amount, delay))
        }
        if (take(UNTIL_NEXT_TURN)) {
            if (!battlegrounds || temporary) fail("下次招募前的增益需要酒馆阶段")
            expect(COMMA)
            val buffs = effect(false)
            if (current.kind !in setOf(PERIOD, EOF)) fail("下次招募前的增益需要完整句末")
            if (buffs.any {
                    when (it) {
                        is EffectSyntax.Buff -> it.temporary
                        is EffectSyntax.ScriptStatBuff -> it.temporary
                        is EffectSyntax.Keyword -> it.temporary
                        is EffectSyntax.GrantDeathrattle -> false
                        else -> true
                    }
                }) fail("下次招募前仅支持同一时长的属性、关键字和能力赋予")
            if (current.kind == PERIOD && tokens.getOrNull(position + 1)?.kind == IMPROVE_DEEP_BLUES) {
                val buff = buffs.singleOrNull() as? EffectSyntax.ScriptStatBuff
                if (type != "SPELL" || buff?.attack != IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1") ||
                    buff.health != IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2") || buff.multiplier != null ||
                    buff.target.type != TargetTypeEnum.MINION || buff.target.mode != TargetModeEnum.CHOSEN || buff.target.count != 1)
                    fail("深沉蓝调需要卡牌的攻血参数")
                position += 2
                return listOf(EffectSyntax.CastDeepBlues(buff.target))
            }
            return listOf(EffectSyntax.UntilNextRecruit(buffs))
        }
        if (current.kind == GAIN && tokens.getOrNull(position + 1)?.kind == LAST_TAVERN_SPELL) {
            val turnEnd = abilityEvent == "TURN_ENDED" && type in setOf("MINION", "BATTLEGROUND_TRINKET")
            val deathrattle = type == "MINION" && abilityKind == "deathrattle"
            if (!battlegrounds || temporary || !(turnEnd || deathrattle))
                fail("复制最近的酒馆法术需要酒馆回合结束或随从亡语")
            position += 2
            expect(OF)
            val count = scriptStatValue()
            measure("张")
            expect(COPY)
            return listOf(EffectSyntax.CopyLastTavernSpell(count))
        }
        val opponentDiscards =
            !battlegrounds && current.kind == OPPONENT && tokens.getOrNull(position + 1)?.kind == DISCARD
        val randomDiscard = current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == DISCARD
        if (opponentDiscards || randomDiscard || !battlegrounds && current.kind == DISCARD) {
            if (temporary) fail("弃牌不能具有临时持续时间")
            if (randomDiscard || opponentDiscards) position++
            expect(DISCARD)
            val count = number()
            if (count <= 0) fail("随机弃牌数量必须大于零")
            if (!randomDiscard && count != 1) fail("多牌弃置需要一并移出手牌后结算弃牌触发")
            measure("张")
            val school = if (!battlegrounds && current.kind == SCHOOL) spellSchool() else null
            val type = when {
                school != null -> {
                    expect(SPELL); TargetTypeEnum.SPELL
                }

                !battlegrounds && take(WEAPON) -> TargetTypeEnum.WEAPON
                !battlegrounds && take(SPELL) -> TargetTypeEnum.SPELL
                else -> TargetTypeEnum.CARD
            }
            if (!take(HAND)) expect(CARD)
            val side = if (opponentDiscards) TextSideEnum.ENEMY else TextSideEnum.FRIENDLY
            val filter = school?.let { RuleCondition.HasTag(EntitySelector.Self, "SPELL_SCHOOL", it.toString()) }
                ?: RuleCondition.Always
            val cards = TargetSyntax(type, side, zones = setOf("HAND"), condition = filter)
            val discard = EffectSyntax.DiscardRandom(count, cards)
            if (school != null && !opponentDiscards && takePhrase("以再造成")) {
                val first = priorEffect as? EffectSyntax.Damage
                if (this.type != "SPELL" || !randomDiscard || count != 1 || first?.target?.mode != TargetModeEnum.CHOSEN)
                    fail("弃法术追加伤害需要原有的单个指定目标")
                val extra = number()
                measure("点")
                take(DAMAGE_UNIT)
                return listOf(
                    EffectSyntax.PresenceConditional(
                        cards, false,
                        listOf(discard, EffectSyntax.Damage(first.target, extra))
                    )
                )
            }
            if (!opponentDiscards && type == TargetTypeEnum.WEAPON && takePhrase("以")) {
                if (count != 1) fail("支付弃牌费用需要单张手牌")
                expect(DRAW)
                return listOf(
                    EffectSyntax.PresenceConditional(
                        cards,
                        false,
                        listOf(discard) + draw(TextSideEnum.FRIENDLY)
                    )
                )
            }
            if (this.type == "HERO_POWER" && abilityKind == "activated" && !opponentDiscards &&
                count == 1 && type == TargetTypeEnum.CARD && current.kind == PERIOD &&
                tokens.getOrNull(position + 1)?.kind == RANDOM && tokens.getOrNull(position + 2)?.kind == SUMMON &&
                tokens.getOrNull(position + 5)?.kind == SAME_COST
            ) {
                position++
                if (takeSameCostSummon()) return listOf(discard.copy(summonAtCost = true))
            }
            return listOf(discard)
        }
        if (!battlegrounds && current.kind == RANDOM && tokens.getOrNull(position + 1)?.text in setOf("将", "获取", "获得") &&
            tokens.getOrNull(position + 2)?.kind == NUMBER && tokens.getOrNull(position + 3)?.text == "张") {
            if (temporary) fail("临时获取手牌需要明确的移除时点")
            position++
            val explicitHand = take(MAKE)
            if (!explicitHand) expect(GAIN)
            val count = number()
            if (count < 1) fail("随机获取的数量必须为正数")
            measure("张")
            if (take(LACKEY)) return listOf(gainLackeys(IntValue.Constant(count), if (explicitHand) null else TextSideEnum.FRIENDLY))
            val cost = if (current.kind == COST) {
                val filter = statFilter()
                if (filter.comparison != StatComparisonEnum.EQUAL) fail("随机获取费用需要确定数值")
                expect(OF)
                filter.value
            } else null
            val cardClass = if (current.kind == CARD_CLASS) constructedClassIds.getValue(tokens[position++].text) else null
            val legendary = take(LEGENDARY)
            val school = if (current.kind == SCHOOL) spellSchool() else null
            val race = if (school == null && current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
            val cardType = when {
                race != null -> { take(MINION); CardTypeEnum.MINION }
                school != null -> { expect(SPELL); CardTypeEnum.SPELL }
                take(SPELL) -> CardTypeEnum.SPELL
                take(MINION) -> CardTypeEnum.MINION
                take(WEAPON) -> CardTypeEnum.WEAPON
                cardClass != null && current.kind == CARD -> null
                else -> fail("随机获取需要明确的牌型或职业")
            }
            if (legendary && cardType != CardTypeEnum.MINION) fail("传说稀有度筛选需要随从牌")
            expect(CARD)
            if (explicitHand) {
                expect(ADD_TO_HAND)
                expect(FRIENDLY)
                expect(HAND)
            }
            val recipient = TargetSyntax(TargetTypeEnum.GAINED_CARD, zones = setOf("HAND"))
            val modifier = handCardModifier(count, cardType, recipient)
            return listOf(EffectSyntax.GainRandomCard(count, cardType, cardClass, school, race, cost, legendary, listOfNotNull(modifier)))
        }
        if (battlegrounds && type == "SPELL" && current.kind == YOU && tokens.getOrNull(position + 1)?.text == "每" &&
            tokens.getOrNull(position + 2)?.kind == CONTROLS) {
            position += 3
            if (number() != 1) fail("按随从数量结算需要逐个计数")
            measure("个")
            val race = minionRaces.getValue(expect(RACE).text)
            take(MINION)
            expect(COMMA)
            val steal = effect(temporary).singleOrNull() as? EffectSyntax.StealTavernCard ?: fail("按随从数量偷取需要酒馆商品")
            val group = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, race = race, excludeDormantAndUntouchable = true)
            return listOf(EffectSyntax.RepeatPerTarget(group, steal))
        }
        val groupRace = position + if (tokens.getOrNull(position + 1)?.kind == OTHER) 2 else 1
        if (battlegrounds && (abilityKind == "battlecry" || abilityEvent == "TURN_ENDED") && !temporary && current.kind == FRIENDLY &&
            tokens.getOrNull(groupRace)?.kind == RACE && tokens.getOrNull(groupRace + 1)?.kind == EACH &&
            tokens.getOrNull(groupRace + 2)?.kind == CONSUME) {
            val consumers = target(selectable = false).copy(excludeDormantAndUntouchable = true)
            expect(EACH)
            return listOf(consumeTavernMinion(consumers))
        }
        val otherSubject = if (current.kind == MAKE) position + 1 else position
        val consumeVerb = otherSubject + if (tokens.getOrNull(otherSubject + 3)?.kind == WILL) 4 else 3
        if (battlegrounds && abilityEvent in setOf("CARD_RESOLVED", "TAVERN_SPELL_CAST") && !temporary &&
            tokens.getOrNull(otherSubject)?.text == "另一个" && tokens.getOrNull(otherSubject + 1)?.kind == FRIENDLY &&
            tokens.getOrNull(otherSubject + 2)?.kind == RACE && tokens.getOrNull(consumeVerb)?.kind == CONSUME) {
            val excluded = when (type) {
                "MINION" -> self
                "BATTLEGROUND_TRINKET" -> TargetSyntax(TargetTypeEnum.EVENT_TARGET)
                else -> fail("其他随从吞食需要明确排除的随从")
            }
            position = otherSubject + 2
            val race = minionRaces.getValue(expect(RACE).text)
            take(WILL)
            val recipient = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, TargetModeEnum.RANDOM,
                other = true, race = race, excluded = excluded, excludeDormantAndUntouchable = true)
            return listOf(consumeTavernMinion(recipient))
        }
        if (battlegrounds && type == "MINION" && !temporary && (current.kind == CONSUME ||
            current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == CONSUME)) {
            take(RANDOM)
            return listOf(consumeTavernMinion(self))
        }
        if (battlegrounds && (current.kind == STEAL_FROM_TAVERN ||
                current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == STEAL_FROM_TAVERN)) {
            if (temporary) fail("偷取酒馆商品不能具有临时持续时间")
            val random = take(RANDOM)
            expect(STEAL_FROM_TAVERN)
            if (!random) {
                expect(TAVERN_TIER)
                if (expect(COST_RANK).text != "最高") fail("偷取的商品需要按最高等级选择")
                expect(OF)
                val count = if (current.kind == NUMBER) number().also { measure("张") } else 1
                if (count < 1) fail("偷取的商品数量必须为正数")
                expect(CARD)
                val steal = EffectSyntax.StealTavernCard(highestTier = true)
                return listOf(if (count == 1) steal else EffectSyntax.Repeat(count, steal))
            }
            if (number() != 1) fail("每次只能随机偷取一个酒馆商品")
            if (current.text == "张") {
                measure("张")
                expect(CARD)
                return listOf(EffectSyntax.StealTavernCard(highestTier = false))
            }
            measure("个")
            val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
            if (race == null) expect(MINION) else take(MINION)
            return listOf(EffectSyntax.StealRandomTavernMinion(race))
        }
        if (battlegrounds && (current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == GAIN ||
                current.text == "获取" && tokens.getOrNull(position + 1)?.kind == TAVERN_TIER)) {
            if (temporary) fail("随机获取酒馆卡牌不能具有临时持续时间")
            val randomPrefix = take(RANDOM)
            expect(GAIN)
            if (take(TAVERN_TIER)) return rewardsForEachTier(randomPrefix)
            val count = scriptStatValue()
            if (count is IntValue.Constant && count.value < 1) fail("随机获取的数量必须为正数")
            measure("张")
            if (takePhrase("元素祈咒")) return listOf(EffectSyntax.GainInvocations(count))
            val currentTierOnly = take(CURRENT_TAVERN_TIER)
            val tier = if (!currentTierOnly && take(TAVERN_TIER)) {
                if (type == "SPELL" && take(ALTERNATIVE)) IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
                else {
                    val value = number()
                    if (value < 1) fail("随机获取的酒馆等级必须为正数")
                    IntValue.Constant(value)
                }
            } else null
            if (currentTierOnly || tier != null) expect(OF)
            val grantsMinionStats = take(GRANTS_MINION_STATS)
            val keyword = if (current.kind in setOf(BATTLECRY, DEATHRATTLE)) cardKeywordTags.getValue(tokens[position++].text) else null
            val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
            val cardType = when {
                race != null -> { take(MINION); CardTypeEnum.MINION }
                keyword != null -> { expect(MINION); CardTypeEnum.MINION }
                take(MINION) -> CardTypeEnum.MINION
                take(TAVERN_SPELL) -> CardTypeEnum.BATTLEGROUND_SPELL
                else -> fail("随机获取需要确定的随从或酒馆法术范围")
            }
            if (grantsMinionStats && cardType != CardTypeEnum.BATTLEGROUND_SPELL) fail("属性值条件需要酒馆法术")
            expect(CARD)
            return listOf(EffectSyntax.GainRandomTavernCard(count, cardType, tier, race, keyword, currentTierOnly, grantsMinionStats))
        }
        if (current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == RAISE_GOLD_CAP) {
            if (!battlegrounds || temporary || type !in setOf("SPELL", "HERO_POWER", "BATTLEGROUND_TRINKET", "MINION"))
                fail("提高铸币上限需要酒馆法术、英雄技能或饰品的永久效果")
            position += 2
            val amount = scriptStatValue()
            measure("枚")
            return listOf(EffectSyntax.RaiseTavernGoldCap(amount))
        }
        if (take(SPEND)) {
            if (current.kind == YOU && tokens.getOrNull(position + 1)?.kind == ALL &&
                tokens.getOrNull(position + 2)?.kind == OF && tokens.getOrNull(position + 3)?.kind == MANA_POINTS) {
                val supported = type == "SPELL" && abilityKind == "onPlay" || type == "MINION" && abilityKind in setOf("battlecry", "deathrattle") ||
                    type in setOf("HERO_POWER", "LOCATION") && abilityKind == "activated"
                if (battlegrounds || temporary || !supported) fail("消耗法力值需要构筑卡牌的主动效果或随从能力")
                position += 4
                if (take(PERIOD)) {
                    if (type != "SPELL" || abilityKind != "onPlay") fail("按实付法力值结算的后续效果需要构筑法术")
                    if (current.kind == CHOOSE) return listOf(EffectSyntax.SpendAllMana(choice(::spentManaGain)))
                    expect(DESTROY)
                    if (number() != 1) fail("消灭效果需要一个指定随从")
                    measure("个")
                    expect(ATTACK)
                    if (expect(AT_MOST).text != "小于或等于") fail("期望攻击力与实付法力值的比较")
                    expect(SPENT)
                    expect(MANA_POINTS)
                    expect(OF)
                    expect(MINION)
                    val tooStrong = RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.Self, "ATK"), IntValue.ManaAfterActionCost)
                    val victim = chosen(TargetSyntax(TargetTypeEnum.MINION, condition = RuleCondition.Not(tooStrong)))
                    return listOf(EffectSyntax.SpendAllMana(EffectSyntax.Destroy(victim)))
                }
                expect(COMMA)
                if (current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == CAST) {
                    position += 2
                    if (number() != 1) fail("随机施法需要一个法术")
                    measure("个")
                    expect(SAME_COST)
                    expect(OF)
                    expect(SPELL)
                    return listOf(EffectSyntax.SpendAllMana(EffectSyntax.CastRandomSpell(IntValue.SpentMana)))
                }
                if (takeSameCostSummon()) return listOf(EffectSyntax.SpendManaForSummon())
                if (take(SUMMON)) {
                    expect(SAME_AMOUNT)
                    expect(OF)
                    return listOf(EffectSyntax.SpendManaForSummon(cardReference()))
                }
                return listOf(EffectSyntax.SpendAllMana(spentManaEffect()))
            }
            if (type != "SPELL" || temporary || abilityKind != "onPlay") fail("消耗护甲造成伤害需要法术")
            val limit = if (current.kind == AT_MOST && current.text == "最多") {
                position++
                number().also { measure("点") }
            } else {
                expect(YOU)
                expect(ALL)
                expect(OF)
                null
            }
            expect(ARMOR)
            expect(PERIOD)
            if (limit != null) {
                expect(EVERY)
                expect(SPEND)
                if (number() != 1) fail("分段伤害需要每次消耗一点护甲")
                measure("点")
                expect(COMMA)
            }
            expect(PREPOSITION)
            val targets = battlefieldTarget(false)
            if (targets.type != TargetTypeEnum.MINION || targets.mode != TargetModeEnum.ALL || targets.side != TextSideEnum.ANY)
                fail("消耗护甲需要全场随从作为伤害目标")
            expect(DAMAGE)
            if (limit != null) {
                val damage = number()
                measure("点")
                expect(DAMAGE_UNIT)
                return listOf(EffectSyntax.Repeat(limit, EffectSyntax.SpendArmorForDamage(targets, 1, damage)))
            }
            expect(EQUAL_TO)
            expect(SPENT)
            expect(ARMOR)
            expect(COUNT)
            expect(OF)
            expect(DAMAGE_UNIT)
            return listOf(EffectSyntax.SpendArmorForDamage(targets))
        }
        if (take(KEEP)) {
            expect(HERO)
            expect(OF)
            val retained = number()
            if (temporary || retained < 1) fail("转化护甲需保留正数英雄生命值")
            measure("点")
            expect(HEALTH)
            expect(COMMA)
            expect(CONVERT_REMAINDER)
            expect(ARMOR)
            return listOf(EffectSyntax.ConvertHealthToArmor(retained))
        }
        if (take(EQUIP)) {
            if (temporary) fail("装备效果无法指定临时持续时间")
            if (current.kind == NUMBER) {
                if (number() != 1) fail("每次只能装备一把武器")
                measure("把")
            }
            if (current.kind in setOf(STATS_PLACEHOLDER, ALTERNATIVE)) fail("装备的武器属性必须明确")
            return listOf(EffectSyntax.EquipWeapon(cardReference()))
        }
        if (take(TRIGGER)) {
            if (temporary || number() != 1) fail("触发能力需要指定一个友方随从")
            measure("个")
            expect(FRIENDLY)
            expect(MINION)
            expect(OF)
            if (battlegrounds && type == "SPELL" && take(BATTLECRY)) {
                val target = chosen(TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, keywords = setOf("战吼")))
                val trigger = EffectSyntax.TriggerTavernBattlecry(target)
                if (current.kind != NUMBER) return listOf(trigger)
                val count = number()
                expect(TIMES)
                if (count < 1) fail("战吼触发次数须为正数")
                return listOf(EffectSyntax.Repeat(count, trigger))
            }
            expect(DEATHRATTLE)
            val target = chosen(TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, keywords = setOf("亡语")))
            return listOf(EffectSyntax.TriggerDeathrattles(target))
        }
        if (current.kind == MAKE && current.text == "使" && tokens.getOrNull(position + 1)?.kind == BOTH_PLAYERS) position++
        if (take(BOTH_PLAYERS)) {
            take(EACH)
            val effects = if (take(GAIN)) {
                val mana = gain(owner, temporary).singleOrNull() as? EffectSyntax.GainMana
                    ?: fail("双方获得的资源需要明确为永久法力水晶")
                listOf(mana, mana.copy(side = TextSideEnum.ENEMY))
            } else {
                expect(DRAW)
                val count = number()
                measure("张")
                expect(CARD)
                listOf(EffectSyntax.Draw(count, TextSideEnum.FRIENDLY), EffectSyntax.Draw(count, TextSideEnum.ENEMY))
            }
            val end = if (current.kind == PERIOD) tokens[position + 1].kind else current.kind
            if (temporary || end !in setOf(EOF, BATTLECRY, DEATHRATTLE, SEMICOLON, OR)) {
                fail("双方效果后需要明确后续效果的执行者")
            }
            return effects
        }
        if (current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == SELECT) {
            position += 2
            val survivor = target()
            if (survivor != TargetSyntax(TargetTypeEnum.MINION, mode = TargetModeEnum.CHOSEN)) fail("随机保留需要单个随从")
            expect(COMMA)
            expect(DESTROY)
            expect(EXCEPT)
            if (expect(SELF).text != "该随从") fail("排除对象必须是随机选中的随从")
            expect(BESIDES)
            take(OF)
            val targets = target(selectable = false)
            if (targets != TargetSyntax(TargetTypeEnum.MINION, other = true, excluded = survivor)) {
                fail("随机保留后需要消灭所有其他随从")
            }
            return listOf(EffectSyntax.DestroyExceptRandom(TargetSyntax(TargetTypeEnum.MINION)))
        }
        val chooseSummon = current.kind == SELECT && tokens.getOrNull(position + 1)?.text == "并" &&
                tokens.getOrNull(position + 2)?.kind == SUMMON
        if (chooseSummon || current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == SUMMON) {
            position += if (chooseSummon) 3 else 2
            if (!chooseSummon && !battlegrounds && current.kind == COST && type in setOf("SPELL", "HERO_POWER", "LOCATION"))
                return summonEach()
            val count = number()
            if (count <= 0) fail("随机召唤数量必须为正数")
            if (expect(MEASURE).text !in setOf("个", "只", "条", "名")) fail("随机召唤需要随从数量单位")
            val raceCompanion = current.kind == RACE && tokens.getOrNull(position + 1)?.text == "伙伴"
            if (count > 1 && (raceCompanion || chooseSummon || current.kind in setOf(COMPANION, BASIC) ||
                    type !in setOf("SPELL", "HERO_POWER", "LOCATION") && !(type == "MINION" && abilityKind == "deathrattle"))) {
                fail("多次随机召唤需要明确的召唤池和战场位置")
            }
            if (current.kind == COMPANION && current.text == "动物伙伴") {
                position++
                return listOf(EffectSyntax.SummonCompanion(CardRaceEnum.BEAST, chooseSummon))
            }
            if (raceCompanion) {
                val race = minionRaces.getValue(expect(RACE).text)
                expect(COMPANION)
                return listOf(EffectSyntax.SummonCompanion(race, chooseSummon))
            }
            if (chooseSummon) fail("缺少明确的伙伴选择池")
            if (!battlegrounds && current.kind == DORMANT) return listOf(summonDormantSeed(count))
            if (!battlegrounds && current.kind in setOf(COST, LEGENDARY, DEATHRATTLE, BATTLECRY, KEYWORD, RACE, MINION)) {
                val costValue = randomSummonCostValue()
                val costFilter =
                    if (costValue == null && current.kind == COST) statFilter().also { expect(OF) } else null
                val cost = costFilter?.takeIf { it.comparison == StatComparisonEnum.EQUAL }?.value
                val range = when (costFilter?.comparison) {
                    null, StatComparisonEnum.EQUAL -> null
                    StatComparisonEnum.AT_MOST -> 0..costFilter.value
                    StatComparisonEnum.AT_LEAST -> costFilter.value..Int.MAX_VALUE
                    else -> fail("随机召唤需要明确的印刷费用范围")
                }
                val legendary = take(LEGENDARY)
                val keyword = summonKeyword()
                val race = if (current.kind == RACE) {
                    val value = minionRaces.getValue(expect(RACE).text)
                    take(MINION)
                    value
                } else {
                    expect(MINION)
                    null
                }
                previous = null
                previousMinion = null
                return listOf(EffectSyntax.SummonRandomMinion(cost, race, count, legendary, range, keyword, costValue))
            }
            expect(BASIC)
            if (expect(RACE).text != "图腾") fail("缺少基础图腾召唤池")
            return listOf(EffectSyntax.SummonTotem(choose = false))
        }
        if (current.kind == MAKE && current.text == "将") {
            val destination = tokens.drop(position).takeWhile { it.kind !in setOf(PERIOD, COMMA, EOF) }
                .firstOrNull { it.kind == ADD_TO_HAND || it.kind == SHUFFLE_INTO }
            if (destination != null) {
                if (temporary) fail("临时生成卡牌尚未支持")
                position++
                if (destination.kind == ADD_TO_HAND) return listOf(addToHand(null))
                if (battlegrounds) fail("洗入牌库需要构筑模式")
                return listOf(shuffleIntoDeck(priorEffect))
            }
        }
        if (current.kind == MAKE && tokens.getOrNull(position + 1)?.kind in setOf(YOU, OPPONENT) &&
            tokens.getOrNull(position + 2)?.kind == GAIN &&
            tokens.getOrNull(position + 4)?.text in setOf("张", "根")) {
            if (temporary) fail("临时生成手牌尚未支持")
            position++
            val side = if (take(YOU)) TextSideEnum.FRIENDLY else { expect(OPPONENT); TextSideEnum.ENEMY }
            expect(GAIN)
            return listOf(addToHand(side))
        }
        if (current.kind == GAIN && current.text == "获取") {
            if (temporary) fail("临时生成手牌尚未支持")
            position++
            if (battlegrounds && takePhrase("全部4张元素祈咒")) return listOf(EffectSyntax.GainInvocations(null))
            return listOf(addToHand(TextSideEnum.FRIENDLY))
        }
        if (current.kind == CHOOSE) return listOf(choice())
        if (take(DISCOVER)) return listOf(discover())
        if (take(SELECT)) {
            val selected = target(namedTavernExclusion = true)
            if (selected.mode != TargetModeEnum.CHOSEN) fail("显式选择需要单一玩家目标")
            explicitSelection = selected
            if (!take(COMMA) && !take(PERIOD)) fail("选择目标后需要效果分隔符")
            if (take(GIVE_TO)) {
                if (battlegrounds || temporary || selected.type != TargetTypeEnum.MINION ||
                    selected.side != TextSideEnum.FRIENDLY || selected.zones != setOf("PLAY")
                ) fail("移交控制权需要选择一个友方战场随从")
                take(FRIENDLY)
                expect(OPPONENT)
                return listOf(EffectSyntax.TakeControl(selected, TextSideEnum.ENEMY))
            }
            if (battlegrounds && !temporary && selected.type == TargetTypeEnum.MINION && selected.side == TextSideEnum.FRIENDLY &&
                current.text == "使" && tokens.getOrNull(position + 1)?.text == "其" && tokens.getOrNull(position + 2)?.kind == CONSUME) {
                position += 2
                return listOf(consumeTavernMinion(selected))
            }
            if (!battlegrounds && !temporary && selected.type == TargetTypeEnum.MINION && selected.zones == setOf("PLAY") &&
                takeSameCostSummon()) return listOf(EffectSyntax.SummonRandomMinion(null, printedCostOf = selected))
            if (battlegrounds && type == "SPELL" && !temporary && current.text == "将" &&
                tokens.getOrNull(position + 1)?.kind == IN_TAVERN) {
                if (selected.type != TargetTypeEnum.MINION) fail("按类型变形酒馆需要选中随从")
                position += 2
                expect(OF)
                expect(ALL)
                expect(MINION)
                expect(TRANSFORM)
                expect(ORIGINAL_TAVERN_TIER)
                expect(OF)
                expect(SELECTED_MINION_TYPE)
                expect(OF)
                expect(MINION)
                return listOf(EffectSyntax.TransformTavernMinions(selected))
            }
            if (battlegrounds && type == "SPELL" && !temporary && take(ADD_TO_TAVERN)) {
                if (selected.type != TargetTypeEnum.MINION) fail("新增酒馆商品需要随从种族")
                val count = number()
                if (count <= 0) fail("新增酒馆商品需要正数数量")
                measure("个")
                expect(SAME_MINION_TYPE)
                expect(MINION)
                return listOf(EffectSyntax.AddMatchingTavernMinion(selected, count))
            }
            if (battlegrounds && type == "SPELL" && !temporary && selected.inTavern && current.text == "获取" &&
                tokens.getOrNull(position + 2)?.text == "张" && tokens.getOrNull(position + 3)?.kind == COPY) {
                position++
                val count = number()
                if (count <= 0) fail("获取复制需要正数张数")
                measure("张")
                expect(COPY)
                return listOf(EffectSyntax.GainTavernCopy(selected, count))
            }
            return listOf(EffectSyntax.Select(selected)) + effect(temporary)
        }
        if (take(RECRUIT)) return listOf(recruitMinion(temporary))
        if (take(SUMMON)) {
            if (!battlegrounds && !temporary && type == "MINION" && tokens.getOrNull(position + 2)?.kind == SELF_COST) {
                if (number() != 1) fail("同费召唤需要单个随从")
                measure("个")
                expect(SELF_COST)
                expect(OF)
                expect(MINION)
                return listOf(EffectSyntax.SummonRandomMinion(null, printedCostOf = self))
            }
            if (!battlegrounds && current.kind == NUMBER && tokens.getOrNull(position + 2)?.text == "动物伙伴") {
                if (temporary || number() != 1) fail("动物伙伴需要单个非临时的基础召唤")
                measure("个")
                expect(COMPANION)
                var extra: RuleCondition? = null
                if (current.kind == COMMA && tokens.getOrNull(position + 1)?.kind == IF) {
                    position += 2
                    noMinionsInDeck()
                    expect(COMMA)
                    if (expect(JOIN).text != "则") fail("额外伙伴需要明确的条件结果")
                    expect(SUMMON)
                    if (number() != 2) fail("无随从牌库需要召唤两个不同的动物伙伴")
                    measure("个")
                    extra = RuleCondition.NoMinionsInDeck
                }
                return listOf(EffectSyntax.SummonCompanion(CardRaceEnum.BEAST, extraDistinctIf = extra))
            }
            if (current.text == "全部" && take(ALL)) {
                if (number() != 3) fail("全部动物伙伴需要明确的三个伙伴")
                measure("个")
                if (expect(COMPANION).text != "动物伙伴" || temporary || battlegrounds) fail("需要构筑的动物伙伴召唤")
                return listOf(EffectSyntax.SummonAllAnimalCompanions)
            }
            return listOf(summon())
        }
        if (!battlegrounds && type == "MINION" && abilityEvent == "ATTACKED" &&
            previous?.type == TargetTypeEnum.EVENT_TARGET && takePhrase("本随从也会攻击该敌人")
        ) {
            return listOf(EffectSyntax.ForcedAttacks(self, TargetSyntax(TargetTypeEnum.EVENT_TARGET)))
        }
        if (take(ATTACK_ACTION)) {
            if (type != "MINION") fail("连续攻击需要随从来源")
            val targets = battlefieldTarget(false)
            val group = targets.mode == TargetModeEnum.ALL && targets.type == TargetTypeEnum.MINION && targets.other
            val hero = !battlegrounds && abilityKind == "battlecry" && targets == owner
            val played =
                !battlegrounds && abilityEvent == "CARD_RESOLVED" && targets.type == TargetTypeEnum.EVENT_TARGET
            if (!group && !hero && !played) fail("缺少确定的攻击对象")
            return listOf(EffectSyntax.ForcedAttacks(self, targets))
        }
        val randomFromZone = current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == FROM
        if (randomFromZone) position++
        if (take(FROM)) {
            if (!take(FRIENDLY)) { expect(YOU); take(OF) }
            val fromHand = take(HAND)
            if (!fromHand) expect(DECK)
            expect(IN)
            val randomSummon = take(RANDOM) || randomFromZone
            if (take(SUMMON)) {
                if (!battlegrounds && !fromHand && !temporary && !randomSummon && type == "MINION" &&
                    abilityEvent == "CARD_RESOLVED" && current.text == "本随从" && take(SELF)
                ) {
                    return listOf(EffectSyntax.RecruitSelfFromDeck)
                }
                val first = recruitMinion(temporary, fromHand)
                if (fromHand || type != "SPELL" || first.condition !is RuleCondition.HasRace) return listOf(first)
                val groups = mutableListOf<EffectSyntax>(first)
                while ((current.kind == COMMA || current.kind == JOIN && current.text in setOf("和", "与", "以及")) &&
                    tokens.getOrNull(position + 1)?.kind == NUMBER &&
                    tokens.getOrNull(position + 2)?.kind == MEASURE && tokens.getOrNull(position + 3)?.kind == RACE) {
                    position++
                    groups += recruitMinion(temporary)
                }
                return groups
            }
            if (!battlegrounds && !fromHand && take(CAST)) {
                if (number() != 1) fail("需要施放牌库中的单张法术")
                val secret = current.text == "个"
                measure(if (secret) "个" else "张")
                if (secret) expect(SECRET) else { expect(SPELL); take(CARD) }
                if (take(OPEN_PAREN)) { expect(RANDOM_TARGETS); expect(CLOSE_PAREN) }
                return listOf(EffectSyntax.CastDeckSpell(secretOnly = secret))
            }
            if (fromHand || randomSummon) fail("需要明确的召唤效果")
            if (take(DISCOVER)) {
                if (battlegrounds || number() != 1) fail("牌库发现需要构筑模式的一张牌")
                measure("张")
                val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
                val cardType = when {
                    race != null -> { take(MINION); CardTypeEnum.MINION }
                    take(SPELL) -> CardTypeEnum.SPELL
                    take(MINION) -> CardTypeEnum.MINION
                    take(WEAPON) -> CardTypeEnum.WEAPON
                    current.kind == CARD -> null
                    else -> fail("牌库发现需要明确的卡牌类型")
                }
                expect(CARD)
                val filter = race?.let { DrawFilterSyntax.Race(it) } ?: cardType?.let { DrawFilterSyntax.Type(it) } ?: DrawFilterSyntax.AnyCard
                if (take(OF)) {
                    expect(COPY)
                    return listOf(EffectSyntax.DiscoverDeckCopy(filter))
                }
                if (cardType == CardTypeEnum.SPELL && race == null) {
                    val start = position
                    take(COMMA)
                    if (current.text == "并" && take(JOIN)) {
                        if (current.text == "对" && tokens.getOrNull(position + 1)?.kind == RANDOM &&
                            tokens.getOrNull(position + 2)?.text == "目标") position += 3
                        if (take(CAST)) return listOf(EffectSyntax.CastDeckSpell(discover = true))
                    }
                    position = start
                }
                return listOf(EffectSyntax.DrawFiltered(filter, TextSideEnum.FRIENDLY, discover = true))
            }
            expect(DRAW)
            return draw(TextSideEnum.FRIENDLY)
        }
        if (take(DRAW)) return draw(TextSideEnum.FRIENDLY)
        if (take(REFRESH)) {
            val side = when {
                take(FRIENDLY) || take(YOU) -> TextSideEnum.FRIENDLY
                take(ENEMY) || take(OPPONENT) -> TextSideEnum.ENEMY
                else -> TextSideEnum.FRIENDLY
            }
            take(ALL)
            take(OF)
            val amount = if (current.kind == NUMBER) number().also { measure("个") } else null
            if (take(EMPTY)) take(OF)
            expect(MANA)
            return listOf(EffectSyntax.RefreshMana(amount, side))
        }
        if (current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == OPPONENT) position++
        if (take(YOU) || take(OPPONENT)) {
            val side = if (tokens[position - 1].kind == YOU) TextSideEnum.FRIENDLY else TextSideEnum.ENEMY
            if (take(EVERY)) {
                expect(HAVE)
                if (number() != 1) fail("比例效果需要逐项计数")
                if (current.kind == MEASURE && current.text == "张") {
                    position++
                    val other = take(OTHER)
                    expect(HAND)
                    expect(COMMA)
                    val hand = TargetSyntax(TargetTypeEnum.CARD, side, other = other, zones = setOf("HAND"))
                    val source = current.text == "本随从" && take(SELF)
                    take(JOIN)
                    if (!source && !temporary && current.kind in setOf(REPEAT, RANDOM)) {
                        val hit = if (take(REPEAT)) {
                            if (number() != 1) fail("按手牌数重复伤害需要每张重复一次")
                            expect(TIMES)
                            priorEffect
                        } else effect(false).singleOrNull()
                        if (hit !is EffectSyntax.Damage || hit.target.mode != TargetModeEnum.RANDOM)
                            fail("按手牌数重复伤害需要明确的随机目标伤害")
                        return listOf(EffectSyntax.RepeatPerTarget(hand, hit))
                    }
                    expect(GAIN)
                    if (type == "MINION" && abilityKind == "battlecry" && !temporary && current.kind == PLUS) {
                        val buff = gain(self, false).singleOrNull() as? EffectSyntax.Buff
                            ?: fail("按手牌张数获得属性需要明确的攻击力或生命值")
                        return listOf(gainStatsPerTarget(hand, buff))
                    }
                    if (side != TextSideEnum.FRIENDLY || other || source) fail("按手牌数量获得护甲需要己方全部手牌")
                    val armor = gain(owner, temporary).singleOrNull() as? EffectSyntax.Armor
                        ?: fail("按手牌数量计算的效果需要获得护甲")
                    return listOf(armor.copy(amount = AmountSyntax.Multiply(AmountSyntax.FriendlyHandSize, armor.amount)))
                }
                if (side != TextSideEnum.FRIENDLY) fail("护甲比例伤害需要己方护甲")
                measure("点")
                expect(ARMOR)
                expect(COMMA)
                take(JOIN)
                val proportional = effect(temporary).singleOrNull() as? EffectSyntax.Damage
                    ?: fail("护甲比例需要单一伤害效果")
                return listOf(proportional.copy(amount = AmountSyntax.Multiply(
                    AmountSyntax.Attribute(owner, "ARMOR"), proportional.amount)))
            }
            if (take(DRAW)) return draw(side)
            if (take(GAIN)) {
                if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.text == "张") return listOf(addToHand(side))
                return gain(owner.copy(side = side), temporary)
            }
            if (side == TextSideEnum.FRIENDLY && take(HURT)) return listOf(receivedDamage(owner))
            fail("期望抽牌、获取卡牌或受到伤害")
        }
        if (take(HURT)) return listOf(receivedDamage(owner))
        if (take(DEAD)) return listOf(EffectSyntax.Destroy(self))
        val random = take(RANDOM)
        if (random && battlegrounds && type == "SPELL" && !temporary && takePhrase("使酒馆中的一个随从变为金色"))
            return listOf(EffectSyntax.MakeRandomTavernMinionGolden)
        if (random && !temporary && type == "SPELL" && !battlegrounds && takePhrase("向敌方随从发射")) {
            val count = number()
            if (count < 1) fail("飞弹数量必须为正数")
            measure("枚")
            if (!takePhrase("飞弹，使其变形成为")) fail("期望每枚飞弹的变形效果")
            expect(COST)
            val change = costChange()
            expect(OF)
            expect(MINION)
            val target = TargetSyntax(
                TargetTypeEnum.MINION, TextSideEnum.ENEMY, TargetModeEnum.RANDOM,
                excludeDormantAndUntouchable = true
            )
            return listOf(EffectSyntax.Repeat(count, EffectSyntax.Evolve(target, change)))
        }
        if (random && take(CAST)) {
            if (temporary || battlegrounds) fail("随机施放构筑法术需要普通对局")
            return listOf(randomSpell())
        }
        val triggeredAttack = abilityEvent == "ARMOR_GAINED" || !battlegrounds && abilityKind == "triggered" &&
                previous == null && tokens.getOrNull(position - 2)?.kind in setOf(COMMA, COLON)
        if (random && type == "MINION" && triggeredAttack && take(ATTACK_ACTION)) {
            val defender = battlefieldTarget(true)
            if (temporary || defender.type !in setOf(TargetTypeEnum.MINION, TargetTypeEnum.CHARACTER) ||
                defender.side != TextSideEnum.ENEMY || defender.mode != TargetModeEnum.RANDOM || defender.count != 1)
                fail("随从的随机攻击需要一个敌方角色或随从")
            return listOf(EffectSyntax.ForcedAttacks(self, defender.copy(excludeDormantAndUntouchable = true)))
        }
        if (current.kind == SWAP_STATS && current.text == "交换") {
            position++
            val target = battlefieldTarget(random)
            expect(OF)
            expect(ATTACK)
            if (expect(JOIN).text !in setOf("和", "与", "以及")) fail("互换需要配对的攻击力和生命值")
            expect(HEALTH)
            return swapAttackHealth(target, temporary)
        }
        val gainAttackFilteredControl = current.kind == GAIN && (
                tokens.getOrNull(position + 1)?.kind == ALL && tokens.getOrNull(position + 2)?.kind == ATTACK ||
                        tokens.getOrNull(position + 1)?.kind == NUMBER && tokens.getOrNull(position + 2)?.text == "个" &&
                        tokens.getOrNull(position + 3)?.kind == ATTACK)
        if (take(TAKE_CONTROL) || gainAttackFilteredControl && take(GAIN)) {
            if (temporary) fail("临时控制权需要归还时机")
            val target = battlefieldTarget(random)
            if (target.type != TargetTypeEnum.MINION) fail("控制权效果需要随从目标")
            take(OF)
            expect(CONTROL)
            if (gainAttackFilteredControl) {
                if (target.side != TextSideEnum.ENEMY || current.kind != EOF &&
                    !(current.kind == PERIOD && tokens.getOrNull(position + 1)?.kind == EOF)
                ) fail("按攻击力获得控制权需要独立的敌方随从目标")
                return listOf(EffectSyntax.TakeControl(target.copy(excludeDormantAndUntouchable = true)))
            }
            return listOf(EffectSyntax.TakeControl(target))
        }
        if (take(PREPOSITION)) {
            if (tokens[position - 1].text == "对" && current.kind == OPPONENT &&
                tokens.getOrNull(position + 1)?.kind == DAMAGE) {
                if (random) fail("对手伤害不能附带随机目标修饰")
                position += 2
                implicitGain = false
                return listOf(damage(remember(TargetSyntax(TargetTypeEnum.HERO, TextSideEnum.ENEMY))))
            }
            if (take(OPPONENT)) {
                expect(SUMMON)
                val summoned = summon() as? EffectSyntax.Summon ?: fail("本随从复制暂不支持召唤到对方战场")
                return listOf(summoned.copy(side = TextSideEnum.ENEMY))
            }
            val target = target(random)
            implicitGain = false
            if (battlegrounds && type == "SPELL" && (current.kind == PLAY ||
                current.kind == EACH && tokens.getOrNull(position + 1)?.kind == PLAY))
                return listOf(playBloodGems(target, temporary))
            if (target.type == TargetTypeEnum.HERO && target.side == TextSideEnum.ANY && target.mode == TargetModeEnum.ALL) take(EACH)
            return when {
                !battlegrounds && current.text == "和" -> listOf(damageWithHero(target))
                current.kind in setOf(DAMAGE, INCLUDE_ADJACENT) -> listOf(targetedDamage(target))
                take(HEAL) -> listOf(heal(target))
                else -> fail("期望造成伤害或恢复生命值")
            }
        }
        if (!battlegrounds && current.text == "迫" && takePhrase("迫使")) {
            val attacker = battlefieldTarget(false)
            return listOf(forcedMinionAttack(attacker))
        }
        if (take(MAKE)) {
            if (current.kind == FRIENDLY && current.text == "你的" && tokens.getOrNull(position + 1)?.kind == HERO &&
                tokens.getOrNull(position + 2)?.kind == OF && tokens.getOrNull(position + 3)?.kind == NUMBER) {
                if (temporary || random) fail("英雄生命转护甲不能随机或限时")
                position += 3
                val amount = number()
                if (amount <= 0) fail("转化的生命值必须为正数")
                measure("点")
                expect(HEALTH)
                expect(CONVERT_TO)
                expect(ARMOR)
                return listOf(EffectSyntax.ConvertHealthToArmor(1, amount))
            }
            if (current.kind == FRIENDLY && current.text == "你的" && tokens.getOrNull(position + 1)?.kind == ARMOR) {
                if (random || temporary) fail("英雄护甲赋值需要永久的确定数值")
                position += 2
                expect(SET_TO)
                val armor = number()
                measure("点")
                return listOf(EffectSyntax.SetArmor(armor))
            }
            if (battlegrounds && current.kind == YOU && tokens.getOrNull(position + 1)?.kind == GAIN &&
                tokens.getOrNull(position + 3)?.kind == GOLD) {
                position += 2
                return gain(owner, temporary)
            }
            if (current.kind == FRIENDLY && tokens.getOrNull(position + 1)?.kind == OPPONENT) position++
            if (take(OPPONENT)) {
                expect(GAIN)
                if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.text == "张") return listOf(addToHand(TextSideEnum.ENEMY))
                return gain(owner.copy(side = TextSideEnum.ENEMY), temporary)
            }
            if (current.kind == EVERY && tokens.getOrNull(position + 1)?.kind == HERO) {
                position++
                if (random) fail("每个英雄不能附带随机目标修饰")
                expect(HERO)
                expect(GAIN)
                implicitGain = false
                val effects = gain(remember(TargetSyntax(TargetTypeEnum.HERO)), temporary)
                if (effects.any { it !is EffectSyntax.Armor }) fail("每个英雄目前仅支持护甲增益")
                return effects
            }
            val transformAll = random && current.kind == ALL && tokens.getOrNull(position + 1)?.kind == MINION &&
                tokens.getOrNull(position + 2)?.kind == TRANSFORM
            val targetStart = position
            val target = target(random && !transformAll, equippedWeapon = true)
            implicitGain = false
            if (take(PERMANENT_GAIN)) return permanentTavernGain(target, temporary)
            if (!battlegrounds && (current.kind == ATTACK_ACTION ||
                        current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == ATTACK_ACTION)
            ) {
                if (tokens.subList(targetStart, position).any { it.kind == ALL }) fail("强制攻击需要单个战场随从")
                return listOf(forcedMinionAttack(target))
            }
            if (battlegrounds && abilityKind == "triggered" && joinsFriendlyHand()) {
                if (target.type != TargetTypeEnum.MINION || target.side != TextSideEnum.FRIENDLY ||
                    target.zones != setOf("PLAY") || target.mode != TargetModeEnum.RANDOM) fail("场上与手牌增益需要友方场上随从")
                position++
                val inHand = this.target(randomPrefix = true)
                if (inHand.type != TargetTypeEnum.MINION || inHand.side != TextSideEnum.FRIENDLY ||
                    inHand.zones != setOf("HAND") || inHand.mode != TargetModeEnum.RANDOM) fail("场上与手牌增益需要友方手牌随从")
                expect(GAIN)
                val buff = gain(target, temporary).singleOrNull() ?: fail("两个区域需要同一项属性增益")
                val handBuff = when (buff) {
                    is EffectSyntax.Buff -> buff.copy(target = inHand)
                    is EffectSyntax.ScriptStatBuff -> buff.copy(target = inHand)
                    else -> fail("两个区域需要同一项属性增益")
                }
                return listOf(buff, handBuff)
            }
            takeDoubledStat(target, temporary)?.let { return listOf(it) }
            if (take(OF)) {
                if (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY") || temporary) {
                    fail("属性赋值需要战场随从和永久持续时间")
                }
                if (take(MINION_STATS)) {
                    expect(SET_TO)
                    val attack = number()
                    expect(SLASH)
                    val health = number()
                    if (health <= 0) fail("设置生命值需要正数")
                    return listOf(EffectSyntax.SetStat(target, AssignedStatsEnum.ATTACK_AND_HEALTH, attack, health))
                }
                val stats = when {
                    take(ATTACK) -> {
                        if (current.kind == JOIN && current.text in setOf("和", "与", "以及")) {
                            position++
                            expect(HEALTH)
                            AssignedStatsEnum.ATTACK_AND_HEALTH
                        } else AssignedStatsEnum.ATTACK
                    }

                    take(HEALTH) -> AssignedStatsEnum.HEALTH
                    else -> fail("属性赋值需要攻击力或生命值")
                }
                if (stats == AssignedStatsEnum.ATTACK_AND_HEALTH && current.kind == SWAP_STATS && current.text == "互换") {
                    position++
                    return swapAttackHealth(target, temporary)
                }
                expect(SET_TO)
                val value = number()
                if (stats != AssignedStatsEnum.ATTACK && value == 0) fail("设置生命值需要正数")
                return listOf(EffectSyntax.SetStat(target, stats, value))
            }
            if (take(TEMPORARY)) {
                expect(GAIN)
                if (abilityEvent == "ATTACKED") {
                    fail("攻击触发中的目标后本回合增益需要核实结算时点")
                }
                if (type == "MINION" && abilityKind == "onPlay" && target.mode == TargetModeEnum.CHOSEN) {
                    fail("抉择随从的无目标出牌规则尚未核实")
                }
                val modifiers = gain(target, temporary = true)
                val gains = modifiers.flatMap { if (it is EffectSyntax.BindTargets) it.effects else listOf(it) }
                if (gains.any { it !is EffectSyntax.Buff && it !is EffectSyntax.Keyword }) {
                    fail("目标后的本回合增益仅支持属性或关键字")
                }
                return modifiers
            }
            if (target.type == TargetTypeEnum.WEAPON && current.kind == LOSE)
                return listOf(loseWeaponDurability(target, temporary))
            if (target.type == TargetTypeEnum.WEAPON && current.kind != GAIN) fail("期望对装备武器的增益或耐久消耗")
            if (current.kind in setOf(FROM, RETURN_TO_HAND)) {
                if (take(FROM)) {
                    expect(BOARD)
                    take(IN)
                }
                expect(RETURN_TO_HAND)
                val selfTrigger = target.type == TargetTypeEnum.SELF && type == "MINION" &&
                        abilityKind == "triggered" && abilityEvent in setOf("HERO_POWER_RESOLVED", "CARD_RESOLVED")
                val attacker = target.type == TargetTypeEnum.EVENT_SOURCE && target.side == TextSideEnum.ENEMY &&
                        abilityEvent == "ATTACK_DECLARED"
                if (temporary || !selfTrigger && !attacker && (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY") ||
                    target.mode == TargetModeEnum.ALL || target.count != 1)) fail("移回手牌暂只支持单个战场随从")
                val destination = when {
                    take(REFERENCE) -> { expect(CARD_OWNER); expect(OF); TextSideEnum.ANY }
                    take(CARD_OWNER) -> { expect(OF); TextSideEnum.ANY }
                    take(FRIENDLY) -> TextSideEnum.FRIENDLY
                    take(ENEMY) -> TextSideEnum.ENEMY
                    take(OPPONENT) -> { expect(OF); TextSideEnum.ENEMY }
                    take(YOU) -> { if (!take(ENEMY)) { expect(OPPONENT); expect(OF) }; TextSideEnum.ENEMY }
                    else -> fail("移回手牌需要明确的接收方")
                }
                expect(HAND)
                if (destination != TextSideEnum.ANY && destination != target.side &&
                    !(selfTrigger && destination == TextSideEnum.FRIENDLY))
                    fail("移回其他玩家手牌的效果尚未支持")
                val returned = target.copy(excludeDormantAndUntouchable = !selfTrigger,
                    other = target.other || abilityKind == "battlecry" && target.mode == TargetModeEnum.CHOSEN)
                return listOf(EffectSyntax.ReturnToHand(remember(returned), returnedCardCostChange()))
            }
            return when {
                take(GAIN) -> if (target == owner && current.kind == TEMPORARY) heroAttackThisTurn(temporary)
                    else gain(target, temporary)
                take(HEAL) -> listOf(heal(target))
                take(DESTROY) -> {
                    if (!(abilityEvent == "DAMAGED" && target.type == TargetTypeEnum.EVENT_TARGET ||
                                abilityEvent == "ATTACK_DECLARED" && target.type == TargetTypeEnum.EVENT_SOURCE))
                        fail("后置消灭需要受伤或宣告攻击的对象")
                    listOf(EffectSyntax.Destroy(target))
                }
                take(FREEZE) -> {
                    if (target.zones != setOf("PLAY")) fail("冻结效果需要战场目标")
                    listOf(EffectSyntax.Keyword(target, "FROZEN"))
                }
                take(SILENCE) -> {
                    if (target.zones != setOf("PLAY")) fail("沉默效果需要战场目标")
                    listOf(EffectSyntax.Silence(target))
                }
                current.kind == TRANSFORM || current.kind == RANDOM && tokens.getOrNull(position + 1)?.kind == TRANSFORM -> {
                    val randomResult = take(RANDOM) || transformAll
                    expect(TRANSFORM)
                    if (target.zones.size != 1) fail("变形效果需要单一区域目标")
                    if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.kind == MEASURE) {
                        if (number() != 1 || current.text !in setOf("个", "只")) fail("变形结果只支持单个随从")
                        position++
                    }
                    if (current.kind in setOf(COST, SAME_COST)) {
                        val eventMinion = target.type == TargetTypeEnum.EVENT_TARGET &&
                                abilityEvent in setOf("SUMMONED", "ATTACK_DECLARED")
                        if (battlegrounds || temporary || target.type != TargetTypeEnum.MINION && !eventMinion ||
                            target.zones != setOf("PLAY")
                        )
                            fail("按费用变形需要构筑战场随从")
                        val change = if (take(SAME_COST)) {
                            if (!randomResult) fail("同费变形需要随机结果")
                            0
                        } else {
                            expect(COST)
                            costChange()
                        }
                        expect(OF)
                        expect(MINION)
                        val eligible = target.copy(excludeDormantAndUntouchable = true,
                            other = target.other || abilityKind == "battlecry" && target.mode == TargetModeEnum.CHOSEN)
                        listOf(EffectSyntax.Evolve(remember(eligible), change))
                    } else {
                        if (randomResult) fail("随机变形需要明确的结果范围")
                        val form = cardReference()
                        if (current.kind == OR && current.text == "或" && target.type == TargetTypeEnum.MINION &&
                            target.mode == TargetModeEnum.RANDOM && target.count == 1 && target.zones == setOf("PLAY")
                        ) {
                            position++
                            if (number() != 1) fail("每种变形结果必须是单个随从")
                            measure("个")
                            val eligible = target.copy(excludeDormantAndUntouchable = true)
                            listOf(
                                EffectSyntax.BindTargets(
                                    eligible,
                                    listOf(EffectSyntax.Transform(eligible, form, cardReference()))
                                )
                            )
                        } else listOf(EffectSyntax.Transform(target, form))
                    }
                }
                else -> fail("期望获得属性、冻结或沉默")
            }
        }
        if (take(DAMAGE)) return listOf(damage(choiceImplicitTarget))
        if (take(HEAL)) return listOf(heal(chosen(TargetSyntax(TargetTypeEnum.CHARACTER))))
        if (take(DESTROY)) {
            if (current.kind == YOU && tokens.getOrNull(position + 1)?.kind == ENEMY &&
                tokens.getOrNull(position + 2)?.kind == ARMOR) {
                if (random || temporary) fail("摧毁护甲需要明确的敌方英雄")
                position += 3
                return listOf(EffectSyntax.SetArmor(0, TextSideEnum.ENEMY))
            }
            val enemy = position + if (random) 2 else 1
            if (tokens.getOrNull(enemy)?.kind == ENEMY && tokens.getOrNull(enemy + 1)?.kind == SECRET) {
                val mode = if (random) {
                    if (number() != 1) fail("随机摧毁奥秘需要一个目标")
                    measure("个")
                    TargetModeEnum.RANDOM
                } else {
                    expect(ALL)
                    TargetModeEnum.ALL
                }
                expect(ENEMY)
                expect(SECRET)
                val secrets = TargetSyntax(TargetTypeEnum.SECRET, TextSideEnum.ENEMY, mode, zones = setOf("SECRET"))
                val destroy = EffectSyntax.Destroy(secrets)
                if (current.kind != PERIOD || tokens.getOrNull(position + 1)?.kind != EVERY ||
                    tokens.getOrNull(position + 2)?.kind != DESTROY) return listOf(destroy)
                if (random || temporary || type != "MINION" || abilityKind != "battlecry") fail("按摧毁奥秘数量增益需要随从战吼")
                position++
                if (expect(EVERY).text != "每") fail("期望每摧毁一个奥秘")
                expect(DESTROY)
                if (number() != 1) fail("每次增益需要按单个奥秘计算")
                measure("个")
                expect(COMMA)
                if (expect(JOIN).text != "便") fail("期望按奥秘数量获得增益")
                expect(GAIN)
                val buff = gain(self, false).singleOrNull() as? EffectSyntax.Buff ?: fail("期望自身攻击力和生命值增益")
                val attack = buff.stats["ATK"] ?: fail("缺少攻击力增益")
                val health = buff.stats["HEALTH"] ?: fail("缺少生命值增益")
                return listOf(EffectSyntax.BindTargets(secrets, listOf(destroy, EffectSyntax.GainStatsPerTarget(secrets, attack, health))))
            }
            val target = battlefieldTarget(random, destroy = true)
            if (!battlegrounds && type == "SPELL" && !temporary && target.type == TargetTypeEnum.MINION &&
                target.mode == TargetModeEnum.CHOSEN && current.kind in setOf(COMMA, PERIOD)) {
                val summon = position + if (tokens.getOrNull(position + 1)?.kind == RANDOM) 2 else 1
                if (tokens.getOrNull(summon)?.kind == SUMMON && tokens.getOrNull(summon + 3)?.kind == SAME_COST) {
                    position = summon + 1
                    val count = number()
                    if (count < 1) fail("替换随从需要正数数量")
                    measure("个")
                    expect(SAME_COST)
                    expect(OF)
                    expect(MINION)
                    expect(IN_ORDER_TO)
                    expect(REPLACE)
                    expect(REFERENCE)
                    return listOf(EffectSyntax.DestroyAndReplaceMinion(target, count))
                }
            }
            if (take(IN_ORDER_TO)) {
                if (type != "SPELL" || temporary || target.type != TargetTypeEnum.MINION ||
                    target.side != TextSideEnum.FRIENDLY || target.mode != TargetModeEnum.CHOSEN || target.count != 1)
                    fail("牺牲需要选择一个友方战场随从")
                val reward = when {
                    take(GAIN) -> gain(owner, temporary = false).singleOrNull() as? EffectSyntax.Armor
                    take(DRAW) -> draw(TextSideEnum.FRIENDLY).singleOrNull() as? EffectSyntax.Draw
                    else -> null
                } ?: fail("牺牲随从需要明确的护甲或抽牌效果")
                return listOf(EffectSyntax.Conditional(target, true, listOf(EffectSyntax.Destroy(target), reward)))
            }
            if (target.type == TargetTypeEnum.WEAPON && type == "MINION" && abilityKind == "battlecry" &&
                !temporary && current.kind == COMMA && tokens.getOrNull(position + 1)?.text == "并") {
                val clause = tokens.drop(position + 2).takeWhile { it.kind !in setOf(PERIOD, EOF) }.map { it.kind }
                val reward = when (clause) {
                    listOf(GAIN, EQUAL_TO, REFERENCE, ATTACK, OF, ARMOR) -> WeaponDestructionRewardEnum.ARMOR_FROM_ATTACK
                    listOf(DRAW, COUNT, EQUAL_TO, REFERENCE, DURABILITY, OF, CARD) -> WeaponDestructionRewardEnum.DRAW_FROM_DURABILITY
                    else -> null
                }
                if (reward != null) {
                    position += 2 + clause.size
                    return listOf(EffectSyntax.DestroyWeapon(target, reward))
                }
            }
            return listOf(EffectSyntax.Destroy(target))
        }
        if (take(SILENCE)) {
            if (current.kind == JOIN && current.text == "并") {
                position++
                expect(DESTROY)
                if (random || current.kind != ALL) fail("沉默并消灭需要明确的全体随从目标")
                val target = battlefieldTarget(false)
                if (target.type != TargetTypeEnum.MINION || target.mode != TargetModeEnum.ALL) {
                    fail("沉默并消灭需要战场上的随从")
                }
                val group = target.copy(excludeDormantAndUntouchable = true)
                return listOf(
                    EffectSyntax.BindTargets(
                        group,
                        listOf(EffectSyntax.Silence(group), EffectSyntax.Destroy(group))
                    )
                )
            }
            return listOf(EffectSyntax.Silence(battlefieldTarget(random)))
        }
        if (take(FREEZE)) {
            if (!random && abilityEvent == "DAMAGED" && take(HURT)) {
                expect(DAMAGE_UNIT)
                expect(OF)
                expect(CHARACTER)
                return listOf(EffectSyntax.Keyword(TargetSyntax(TargetTypeEnum.EVENT_TARGET), "FROZEN"))
            }
            val center = battlefieldTarget(random)
            val freeze = EffectSyntax.Keyword(center, "FROZEN")
            if (take(INCLUDE_ADJACENT)) {
                if (center.type != TargetTypeEnum.MINION || center.mode !in setOf(TargetModeEnum.CHOSEN, TargetModeEnum.RANDOM) || center.count != 1)
                    fail("冻结中心及相邻随从需要一个中心随从")
                val anchor = if (center.mode == TargetModeEnum.RANDOM) center.copy(excludeDormantAndUntouchable = true) else center
                val group = TargetSyntax(TargetTypeEnum.MINION, adjacentTo = anchor, includeCenter = true,
                    excludeDormantAndUntouchable = true)
                val effects = mutableListOf<EffectSyntax>(EffectSyntax.Keyword(group, "FROZEN"))
                if (current.kind == COMMA && tokens.getOrNull(position + 1)?.text == "并" &&
                    tokens.getOrNull(position + 2)?.text == "对" && tokens.getOrNull(position + 3)?.text == "它们") {
                    position += 4
                    expect(DAMAGE)
                    effects += damage(group)
                } else if (current.kind == COMMA && tokens.getOrNull(position + 1)?.text == "并" &&
                    tokens.getOrNull(position + 2)?.kind == DESTROY && tokens.getOrNull(position + 3)?.text == "其中") {
                    position += 4
                    expect(DAMAGED)
                    take(OF)
                    expect(MINION)
                    val damaged = RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.Self, "DAMAGE"), IntValue.Constant(0))
                    effects += EffectSyntax.Destroy(group, damaged)
                }
                previous = null
                previousMinion = null
                return listOf(EffectSyntax.Select(center), EffectSyntax.BindTargets(group, effects))
            }
            if (!takeAdjacentDamage()) return listOf(freeze)
            if (center.type != TargetTypeEnum.MINION || center.mode != TargetModeEnum.CHOSEN)
                fail("冻结后对相邻随从造成伤害需要指定单个随从")
            val adjacent = TargetSyntax(TargetTypeEnum.MINION, adjacentTo = center)
            return listOf(EffectSyntax.BindTargets(adjacent, listOf(freeze, damage(adjacent))))
        }
        if (current.kind in setOf(FRIENDLY, ENEMY, OTHER, ALL, SELF, ADJACENT, HERO, MINION, RACE, CHARACTER, REFERENCE)) {
            val recipient = target(random)
            implicitGain = false
            takeDoubledStat(recipient, temporary)?.let { return listOf(it) }
            return when {
                take(PERMANENT_GAIN) -> permanentTavernGain(recipient, temporary)
                take(GAIN) -> gain(recipient, temporary)
                take(POSSESS) -> {
                    if (!temporary && type in setOf("SPELL", "HERO_POWER")) fail("持续拥有属性需要光环来源")
                    gain(recipient, temporary)
                }
                take(HEAL) -> listOf(heal(recipient))
                take(HURT) -> listOf(receivedDamage(recipient))
                current.kind == KEYWORD -> gain(recipient, temporary)
                else -> fail("期望目标获得属性、恢复生命或受到伤害")
            }
        }
        if (random) fail("随机效果缺少目标")
        val implicit = choiceImplicitTarget ?: if (type in setOf("MINION", "WEAPON")) self else owner
        if (take(PERMANENT_GAIN)) {
            previous = implicit
            implicitGain = choiceImplicitTarget == null
            return permanentTavernGain(implicit, temporary)
        }
        if (take(HAVE)) {
            if (type == "SPELL" && (implicitGain || previous == null)) fail("关键字赋予缺少明确的法术效果目标")
            if (previous?.mode == TargetModeEnum.RANDOM) fail("后续关键字赋予需要保存首次随机目标")
            return listOf(EffectSyntax.Keyword(previous ?: implicit, expect(KEYWORD).text, temporary))
        }
        if (current.kind == GAIN && tokens.getOrNull(position + 1)?.kind == NUMBER &&
            tokens.getOrNull(position + 2)?.text == "张") {
            position++
            return listOf(addToHand(TextSideEnum.FRIENDLY))
        }
        if (take(GAIN) || current.kind in setOf(PLUS, MINUS)) {
            val continuedHero = previous == owner && !implicitGain
            val effects = gain(implicit, temporary, implicitRecipient = choiceImplicitTarget == null)
            if (type == "SPELL" && choiceImplicitTarget == null && !continuedHero &&
                effects.any { it is EffectSyntax.Buff || it is EffectSyntax.Keyword }) {
                fail("属性或关键字增益缺少明确的法术效果目标")
            }
            implicitGain = choiceImplicitTarget == null && !continuedHero
            previous = implicit
            return effects
        }
        fail("无法解析效果")
    }

    private fun randomSpell(): EffectSyntax.CastRandomSpell {
        val count = number()
        if (count < 1) fail("随机施法需要正数次数")
        measure("个")
        val costs = if (current.kind == COST) {
            val filter = statFilter()
            expect(OF)
            when (filter.comparison) {
                StatComparisonEnum.AT_LEAST -> filter.value..Int.MAX_VALUE
                StatComparisonEnum.AT_MOST -> 0..filter.value
                StatComparisonEnum.EQUAL -> filter.value..filter.value
                else -> fail("未支持的随机法术费用范围")
            }
        } else 0..Int.MAX_VALUE
        val cardClass = if (current.kind == CARD_CLASS) constructedClassIds.getValue(tokens[position++].text) else null
        val secret = take(SECRET)
        if (!secret) expect(SPELL)
        if (take(OPEN_PAREN)) {
            expect(RANDOM_TARGETS)
            expect(CLOSE_PAREN)
        }
        return EffectSyntax.CastRandomSpell(filter = RandomSpellFilter(costs, cardClass, secret), count = count)
    }

    private fun spentManaGain(): EffectSyntax {
        val durationFirst = take(TEMPORARY)
        expect(GAIN)
        if (durationFirst || take(TEMPORARY)) {
            take(OF)
            expect(SAME_AMOUNT)
            take(OF)
            expect(ATTACK)
            return EffectSyntax.ScriptStatBuff(owner, IntValue.Constant(1), null, temporary = true, multiplier = IntValue.SpentMana)
        }
        if (expect(DOUBLE_STAT).text != "双倍") fail("期望按实付法力值的两倍获得护甲")
        expect(OF)
        expect(ARMOR)
        return EffectSyntax.Armor(AmountSyntax.Multiply(AmountSyntax.SpentMana, AmountSyntax.Constant(2)))
    }

    private fun spentManaEffect(): EffectSyntax {
        if (current.kind in setOf(TEMPORARY, GAIN)) {
            if (type != "SPELL" || abilityKind != "onPlay") fail("按实付法力值获得英雄属性需要构筑法术")
            return spentManaGain()
        }
        if (take(EVERY)) {
            if (type != "MINION" || abilityKind != "battlecry") fail("按实付法力值获得属性需要随从战吼")
            expect(SPEND)
            if (number() != 1) fail("属性增益按每点实付法力值计算")
            measure("点")
            expect(MANA_POINTS)
            expect(COMMA)
            if (expect(JOIN).text != "便") fail("期望每点法力值的属性增益")
            expect(GAIN)
            expect(PLUS)
            val attack = number()
            expect(SLASH)
            expect(PLUS)
            val health = number()
            return EffectSyntax.ScriptStatBuff(self, IntValue.Constant(attack), IntValue.Constant(health),
                temporary = false, multiplier = IntValue.SpentMana)
        }
        val heal = take(HEAL)
        val target = if (heal) chosen(TargetSyntax(TargetTypeEnum.CHARACTER)) else {
            expect(PREPOSITION)
            battlefieldTarget(false).also { expect(DAMAGE) }
        }
        expect(EQUAL_TO)
        expect(SPENT)
        expect(MANA_POINTS)
        expect(COUNT)
        val amount = if (current.kind == NUMBER) {
            val multiplier = number()
            if (multiplier < 1 || current.text != "倍") fail("实付法力值的倍数需要正整数")
            position++
            AmountSyntax.Multiply(AmountSyntax.SpentMana, AmountSyntax.Constant(multiplier))
        } else AmountSyntax.SpentMana
        expect(OF)
        expect(if (heal) HEALTH else DAMAGE_UNIT)
        return if (heal) EffectSyntax.Heal(target, amount) else EffectSyntax.Damage(target, amount)
    }

    private fun forcedMinionAttack(attacker: TargetSyntax): EffectSyntax.ForcedAttacks {
        if (attacker.type != TargetTypeEnum.MINION || attacker.mode !in setOf(
                TargetModeEnum.CHOSEN,
                TargetModeEnum.RANDOM
            ) ||
            attacker.count != 1 || attacker.zones != setOf("PLAY")
        ) fail("强制攻击需要单个战场随从")
        val random = take(RANDOM)
        expect(ATTACK_ACTION)
        val defender = if (!random && take(ADJACENT)) {
            if (attacker.mode != TargetModeEnum.CHOSEN) fail("相邻攻击需要确定的中心随从")
            take(OF)
            if (number() != 1) fail("相邻攻击需要一个随从")
            measure("个")
            expect(MINION)
            TargetSyntax(TargetTypeEnum.MINION, mode = TargetModeEnum.RANDOM, adjacentTo = attacker)
        } else {
            if (!random) fail("强制攻击缺少受击者的选择方式")
            val start = position
            val enemy = battlefieldTarget(true)
            if (enemy.type != TargetTypeEnum.MINION || enemy.side != TextSideEnum.ENEMY || enemy.count != 1 ||
                enemy.mode != TargetModeEnum.RANDOM || tokens.subList(start, position).any { it.kind == ALL }
            )
                fail("随机攻击需要一个敌方随从")
            if (attacker.side == TextSideEnum.FRIENDLY) enemy
            else if (attacker.mode == TargetModeEnum.CHOSEN) enemy.copy(other = true, excluded = attacker)
            else fail("随机攻击者与受击者的阵营重叠")
        }
        val actor =
            if (attacker.mode == TargetModeEnum.RANDOM) attacker.copy(excludeDormantAndUntouchable = true) else attacker
        return EffectSyntax.ForcedAttacks(actor, defender.copy(excludeDormantAndUntouchable = true))
    }

    private fun battlefieldTarget(random: Boolean, destroy: Boolean = false): TargetSyntax {
        val target = target(random, equippedWeapon = destroy, destroyLocation = destroy)
        if (target.zones != setOf("PLAY")) fail("该效果需要战场目标")
        return target
    }

    private fun takeDoubledStat(target: TargetSyntax, temporary: Boolean): EffectSyntax? {
        val stat = if (current.kind == OF) position + 1 else position
        val kind = tokens.getOrNull(stat)?.kind
        if (kind !in setOf(ATTACK, HEALTH) || tokens.getOrNull(stat + 1)?.text != "翻倍") return null
        if (temporary || target != self && (target.type != TargetTypeEnum.MINION || target.mode !in setOf(TargetModeEnum.CHOSEN, TargetModeEnum.LEFTMOST, TargetModeEnum.RIGHTMOST) ||
                    target.count != 1 || target.zones != setOf("PLAY"))) {
            fail("属性翻倍需要单个战场随从")
        }
        position = stat + 2
        return if (kind == ATTACK) EffectSyntax.DoubleAttack(target) else EffectSyntax.DoubleHealth(target)
    }

    private fun swapAttackHealth(target: TargetSyntax, temporary: Boolean): List<EffectSyntax> {
        if (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY") || temporary) {
            fail("攻血互换需要战场随从和永久持续时间")
        }
        val excludeSource = abilityKind == "battlecry" && target.mode == TargetModeEnum.CHOSEN
        return listOf(
            EffectSyntax.SwapAttackHealth(
                target.copy(
                    other = target.other || excludeSource, excludeDormantAndUntouchable = true
                )
            )
        )
    }

    private fun choice(parseBranch: (() -> EffectSyntax)? = null): EffectSyntax.Choose {
        val start = expect(CHOOSE)
        take(COLON)
        val outerSelection = selection
        val outerPrevious = previous
        val outerMinion = previousMinion
        val outerImplicit = choiceImplicitTarget
        val outerExplicit = explicitSelection
        val outerGain = implicitGain
        val branches = mutableListOf<ChoiceBranchSyntax>()
        val targets = mutableListOf<TargetSyntax?>()
        var inheritedTarget: TargetSyntax? = null
        do {
            val branchStart = position
            selection = outerSelection
            previous = outerPrevious
            previousMinion = outerMinion
            explicitSelection = outerExplicit
            implicitGain = outerGain
            val repeatsDamage = current.kind == DAMAGE && branches.firstOrNull()?.effects?.firstOrNull() is EffectSyntax.Damage
            choiceImplicitTarget = if (current.kind in setOf(PLUS, MINUS) || repeatsDamage) inheritedTarget else null
            if (choiceImplicitTarget?.mode == TargetModeEnum.CHOSEN) selection = choiceImplicitTarget
            val inheritedDiscover = battlegrounds && current.kind in setOf(NUMBER, STATS_PLACEHOLDER) &&
                    tokens.getOrNull(position + 1)?.text == "张" && tokens.getOrNull(position + 2)?.kind == CURRENT_TAVERN_TIER &&
                    branches.firstOrNull()?.effects?.singleOrNull() is EffectSyntax.DiscoverCurrentTier
            val effects = if (parseBranch != null) {
                listOf(parseBranch())
            } else if (current.kind == PLUS && branches.firstOrNull()?.effects?.singleOrNull() is EffectSyntax.IncreaseBloodGems) {
                listOf(bloodGemBonus()) + sequence(stopAtChoice = true)
            } else if (current.kind == PLUS && branches.firstOrNull()?.effects?.singleOrNull() is EffectSyntax.IncreaseTavernSpellStats) {
                val (attack, health) = statIncrease()
                listOf(EffectSyntax.IncreaseTavernSpellStats(attack, health)) + sequence(stopAtChoice = true)
            } else if (inheritedDiscover) {
                listOf(discover()) + sequence(stopAtChoice = true)
            } else if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.kind == MEASURE &&
                branches.firstOrNull()?.effects?.lastOrNull() is EffectSyntax.Summon) {
                listOf(summon()) + sequence(stopAtChoice = true)
            } else sequence(stopAtChoice = true)
            if (effects.isEmpty()) fail("抉择选项缺少效果")
            if (branches.isEmpty()) inheritedTarget = previous
            targets += selection
            val label = tokens.subList(branchStart, position).joinToString("") { it.text }.trimEnd('。')
            branches += ChoiceBranchSyntax(label, effects)
            if (take(SEMICOLON)) expect(OR) else if (!take(OR)) break
        } while (true)
        if (branches.size < 2) throw CardSyntaxException(start, "抉择需要至少两个选项")
        if (targets.distinct().size > 1) {
            throw CardSyntaxException(start, "抉择选项的指向不同，SDK 尚不支持分支目标声明")
        }
        selection = targets.first()
        previous = outerPrevious
        previousMinion = outerMinion
        choiceImplicitTarget = outerImplicit
        explicitSelection = outerExplicit
        implicitGain = outerGain
        return EffectSyntax.Choose(branches)
    }

    private fun discover(): EffectSyntax {
        if (battlegrounds && current.kind in setOf(NUMBER, STATS_PLACEHOLDER) &&
            tokens.getOrNull(position + 1)?.text in setOf("张", "个") && tokens.getOrNull(position + 2)?.kind == CURRENT_TAVERN_TIER) {
            val count = scriptStatValue()
            if (count is IntValue.Constant && count.value < 1) fail("发现次数必须为正数")
            position += 2
            expect(OF)
            if (take(TAVERN_SPELL)) {
                expect(CARD)
                return EffectSyntax.DiscoverTavernSpell(count, upToTier = false)
            }
            expect(MINION)
            take(CARD)
            return EffectSyntax.DiscoverCurrentTier(count)
        }
        val count = number()
        if (battlegrounds && current.text in setOf("张", "个") && tokens.getOrNull(position + 1)?.kind == TAVERN_TIER) {
            if (count < 1) fail("发现次数必须为正数")
            position += 2
            val tier = if (take(ALTERNATIVE)) null else number()
            if (tier != null && tier < 1) fail("酒馆等级必须为正数")
            expect(OF)
            expect(MINION)
            take(CARD)
            return EffectSyntax.DiscoverTier(tier, count)
        }
        measure("张")
        if (battlegrounds && take(TAVERN_SPELL)) {
            expect(CARD)
            return EffectSyntax.DiscoverTavernSpell(IntValue.Constant(count), upToTier = true)
        }
        val classFilter = if (!battlegrounds && current.kind == OTHER && current.text in setOf("另一职业", "任意职业")) {
            val filter = tokens[position++].text
            expect(OF)
            filter
        } else null
        val cost = if (current.kind == COST) {
            val filter = statFilter()
            if (filter.comparison != StatComparisonEnum.EQUAL) fail("发现费用筛选需要确定数值")
            expect(OF)
            filter.value
        } else null
        val keywords = linkedSetOf<String>()
        take(HAVE)
        while (current.kind in setOf(KEYWORD, BATTLECRY, DEATHRATTLE, SPELL_POWER)) {
            keywords += tokens[position++].text
        }
        take(OF)
        val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
        val cardClass = if (!battlegrounds && current.kind == CARD_CLASS) constructedClassIds.getValue(tokens[position++].text) else null
        val school = if (!battlegrounds && current.kind == SCHOOL) spellSchool() else null
        val lackey = !battlegrounds && take(LACKEY)
        val legendary = !battlegrounds && take(LEGENDARY)
        val secret = !battlegrounds && take(SECRET)
        if (secret) keywords += "奥秘"
        val cardType = when {
            lackey -> "MINION"
            secret -> "SPELL"
            race != null -> { take(MINION); "MINION" }
            school != null -> { expect(SPELL); "SPELL" }
            take(SPELL) -> "SPELL"
            take(MINION) -> "MINION"
            !battlegrounds && take(WEAPON) -> "WEAPON"
            !battlegrounds && take(LOCATION) -> "LOCATION"
            current.kind == CARD -> null
            else -> fail("期望发现的卡牌类型")
        }
        if (legendary && cardType != "MINION") fail("传说发现需要随从牌")
        if (classFilter != null && cardClass != null) fail("发现职业筛选不能重复")
        expect(CARD)
        val recipient = TargetSyntax(TargetTypeEnum.DISCOVERED_CARD, zones = setOf("HAND"))
        val modifier = if (!battlegrounds) handCardModifier(count, cardType?.let(CardTypeEnum::valueOf), recipient) else null
        return EffectSyntax.Discover(count, cardType, keywords, cost, race, school, cardClass, listOfNotNull(modifier), lackey, legendary, classFilter)
    }

    private fun gainLackeys(count: IntValue, recipient: TextSideEnum?): EffectSyntax.GainLackeys {
        expect(CARD)
        if ((recipient ?: handRecipient()) != TextSideEnum.FRIENDLY) fail("获取跟班需要置入己方手牌")
        return EffectSyntax.GainLackeys(count)
    }

    private fun handRecipient(): TextSideEnum {
        expect(ADD_TO_HAND)
        val side = when {
            take(FRIENDLY) -> TextSideEnum.FRIENDLY
            take(ENEMY) -> TextSideEnum.ENEMY
            take(OPPONENT) -> { expect(OF); TextSideEnum.ENEMY }
            take(YOU) -> { expect(ENEMY); TextSideEnum.ENEMY }
            else -> fail("生成手牌需要明确的接收方")
        }
        expect(HAND)
        return side
    }

    private fun shuffleIntoDeck(priorEffect: EffectSyntax?): EffectSyntax {
        val count = if (current.kind == NUMBER) number().also {
            if (it <= 0) fail("洗入卡牌数量必须大于零")
            measure("张")
        } else {
            if (current.kind != OPEN_QUOTE) fail("洗入牌库需要明确的新卡牌名称或数量")
            1
        }
        val reference = cardReference(setOf(SHUFFLE_INTO))
        val rawName = if (reference.name.endsWith("”牌")) reference.name.dropLast(1) else reference.name
        val name = rawName.removeSurrounding("“", "”")
        if (name.isEmpty() || name.contains('“') || name.contains('”') || reference.requiresRelatedCard)
            fail("洗入牌库需要完整的新卡牌名称")
        expect(SHUFFLE_INTO)
        val side = if (current.text == "你的") {
            position++
            TextSideEnum.FRIENDLY
        } else {
            take(YOU)
            if (current.text != "对手的") fail("洗入牌库需要明确的所属方")
            position++
            TextSideEnum.ENEMY
        }
        expect(DECK)
        val whenDrawn = shuffledDrawExplanation(name, side, priorEffect)
        return EffectSyntax.ShuffleIntoDeck(reference.copy(name = name), count, side, whenDrawn)
    }

    private fun shuffledDrawExplanation(name: String, side: TextSideEnum, priorEffect: EffectSyntax?): EffectSyntax? {
        val start = position
        if (!take(PERIOD) && !take(COMMA)) return null
        take(WHEN_EVENT)
        val unnamed = takePhrase("抽到时")
        val whenDrawn = unnamed || takePhrase("抽到“$name”时") || takePhrase("抽到${name}时") ||
                side == TextSideEnum.FRIENDLY && takePhrase("你抽到该牌")
        if (!whenDrawn) {
            position = start
            return null
        }
        if (takePhrase("会造成疲劳伤害")) return EffectSyntax.Fatigue(TextSideEnum.FRIENDLY)
        if (unnamed) take(COMMA) else expect(COMMA)
        if (take(SUMMON)) return summon() as? EffectSyntax.Summon ?: fail("抽到时的召唤说明需要明确的随从")
        if (takePhrase("便会受到")) {
            val fixed = !current.text.startsWith('$')
            val damage = number()
            measure("点")
            expect(DAMAGE_UNIT)
            return EffectSyntax.Damage(owner, AmountSyntax.Constant(damage), fixed)
        }
        if (takePhrase("再造成")) {
            val fixed = !current.text.startsWith('$')
            val damage = number()
            measure("点")
            expect(DAMAGE_UNIT)
            val hit = priorEffect as? EffectSyntax.Damage
            if (side != TextSideEnum.FRIENDLY || hit == null || hit.target != TargetSyntax(TargetTypeEnum.HERO, TextSideEnum.ENEMY) ||
                hit.amount != AmountSyntax.Constant(damage) || hit.fixed != fixed) fail("再次造成伤害需要紧接对敌方英雄的同值伤害")
            return hit
        }
        if (current.kind in setOf(RANDOM, GAIN)) {
            val description = CardTextGrammar(tokens.subList(position, tokens.size), "SPELL")
            val printed = description.effect(temporary = false).singleOrNull()
            if (description.current.kind in setOf(PERIOD, EOF) &&
                (printed is EffectSyntax.Armor || printed is EffectSyntax.CastRandomSpell || printed is EffectSyntax.SummonRandomMinion)) {
                position += description.position
                return printed
            }
        }
        fail("无法确定洗入卡牌抽到时的效果")
    }

    private fun addToHand(recipient: TextSideEnum?): EffectSyntax {
        val count = if (battlegrounds && current.kind == STATS_PLACEHOLDER && tokens.getOrNull(position + 1)?.text == "张") {
            scriptStatValue().also { measure("张") }
        } else if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.kind == MEASURE) {
            val copies = number()
            if (copies <= 0) fail("生成手牌数量必须大于零")
            if (current.text !in setOf("张", "根")) fail("生成手牌需要明确的卡牌数量")
            position++
            IntValue.Constant(copies)
        } else IntValue.Constant(1)
        if (!battlegrounds && take(LACKEY)) return gainLackeys(count, recipient)
        val spec = cardReference(setOf(ADD_TO_HAND), allowAllMinionTypes = true)
        var name = spec.name
        val suffix = listOf("法术牌", "随从牌", "武器牌").firstOrNull { name.endsWith(it) }
        val cardType = when (suffix) {
            "法术牌" -> "SPELL"
            "随从牌" -> "MINION"
            "武器牌" -> "WEAPON"
            else -> null
        }
        if (suffix != null && !spec.requiresRelatedCard) name = name.removeSuffix(suffix)
        if (name.startsWith("“") && name.endsWith("”")) name = name.substring(1, name.length - 1)
        if (name.isEmpty() || name.any { it == '“' || it == '”' }) fail("生成手牌缺少完整卡牌名称")
        val side = recipient ?: handRecipient()
        val bloodGemKeyword = if (battlegrounds && name == "鲜血宝石" && current.kind == PERIOD &&
            tokens.getOrNull(position + 1)?.kind == BLOOD_GEM_BONUS) {
            position += 2
            expect(KEYWORD).text
        } else null
        if (battlegrounds && type == "HERO_POWER" && current.kind == PERIOD && spec.printedAbility == null) {
            val prefix = CardTextLexer.tokenize("${name}可以").dropLast(1)
            if (prefix.indices.all { tokens.getOrNull(position + 1 + it)?.text == prefix[it].text }) {
                position += 1 + prefix.size
                val start = position
                while (current.kind !in setOf(PERIOD, EOF)) position++
                if (position == start) fail("手牌说明缺少法术效果")
                val description = tokens.subList(start, position).joinToString("") { it.text }
                return EffectSyntax.AddToHand(spec.copy(name = name, printedAbility = description), "SPELL", count, side)
            }
        }
        return EffectSyntax.AddToHand(spec.copy(name = name, bloodGemKeyword = bloodGemKeyword), cardType, count, side)
    }

    private fun randomSummonCostValue(): IntValue? {
        if (current.kind != COST || tokens.getOrNull(position + 1)?.kind != EQUAL_TO) return null
        position += 2
        val value = when {
            takeFriendlyHandSize() -> IntValue.Count(EntitySelector.InZone("HAND"))
            take(OVERHEAL) -> {
                if (abilityEvent != "OVERHEALED") fail("过量治疗量需要过量治疗事件")
                if (current.text != "量") fail("期望过量治疗量")
                position++
                IntValue.EventAmount
            }

            else -> fail("期望己方手牌数量或过量治疗量")
        }
        expect(OF)
        return value
    }

    private fun summonDormantSeed(count: Int): EffectSyntax.SummonDormantSeed {
        expect(DORMANT)
        expect(OF)
        return EffectSyntax.SummonDormantSeed(expect(SEED).text, count)
    }

    private fun summonKeyword(): String? {
        if (current.kind !in setOf(DEATHRATTLE, BATTLECRY, KEYWORD)) return null
        return cardKeywordTags[tokens[position++].text] ?: fail("随机召唤需要可筛选的印刷关键词")
    }

    private fun summonEach(): List<EffectSyntax> {
        fun separator() = current.kind == COMMA || current.kind == JOIN && current.text in setOf("和", "与", "以及")
        val firstCost = statFilter()
        if (firstCost.comparison != StatComparisonEnum.EQUAL) fail("逐项召唤需要明确的印刷费用")
        val costs = mutableListOf(firstCost.value)
        while (separator()) {
            position++
            expect(OPEN_PAREN)
            costs += number()
            expect(CLOSE_PAREN)
        }
        expect(OF)
        val keyword = summonKeyword()
        val races = mutableListOf<CardRaceEnum>()
        if (current.kind == RACE) {
            races += minionRaces.getValue(expect(RACE).text)
            while (separator()) {
                position++
                races += minionRaces.getValue(expect(RACE).text)
            }
            take(MINION)
        } else expect(MINION)
        expect(EACH)
        if (number() != 1) fail("逐项召唤需要每项一个随从")
        measure("个")
        if (costs.size > 1 && races.size > 1) fail("多个费用和种族需要明确对应关系")
        previous = null
        previousMinion = null
        return if (races.size > 1) races.map { EffectSyntax.SummonRandomMinion(costs.single(), it, keyword = keyword) }
        else costs.map { EffectSyntax.SummonRandomMinion(it, races.singleOrNull(), keyword = keyword) }
    }

    private fun recruitMinion(temporary: Boolean, fromHand: Boolean = false): EffectSyntax.RecruitMinion {
        if (battlegrounds || temporary) fail("从手牌或牌库召唤需要构筑模式的非临时效果")
        val count = number()
        if (count <= 0 || expect(MEASURE).text !in setOf("个", "名", "只", "条")) fail("招募需要明确的随从数量")
        val costLimit = if (take(AFFORDABLE)) {
            RuleCondition.Not(
                RuleCondition.GreaterThan(
                    IntValue.Tag(EntitySelector.Self, "COST"),
                    IntValue.ManaAfterActionCost
                )
            )
        } else null
        val rarity = if (take(LEGENDARY)) RuleCondition.HasTag(EntitySelector.Self, "RARITY", "5") else null
        val filter = if (current.kind in setOf(COST, ATTACK)) statFilter().also { expect(OF) } else null
        val keyword = if (current.kind in setOf(KEYWORD, DEATHRATTLE, BATTLECRY)) {
            cardKeywordTags[tokens[position++].text] ?: fail("招募条件缺少可筛选的关键字")
        } else null
        val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
        val name = if (!fromHand && race == null && filter == null && keyword == null && rarity == null && costLimit == null && current.kind in setOf(UNKNOWN, OPEN_QUOTE)) {
            val quoted = take(OPEN_QUOTE)
            val start = position
            if (quoted) {
                while (current.kind !in setOf(CLOSE_QUOTE, EOF)) position++
            } else {
                while (current.kind !in setOf(EOF, PERIOD, SEMICOLON, COMMA, JOIN)) position++
            }
            val value = tokens.subList(start, position).joinToString("") { it.text }
            if (quoted) expect(CLOSE_QUOTE)
            if (value.isEmpty()) fail("指名招募需要随从名称")
            value
        } else {
            if (race == null) expect(MINION) else take(MINION)
            null
        }
        val conditions = listOfNotNull(
            costLimit, rarity, filter?.let { statCondition(it) }, keyword?.let { keywordCondition(it) },
            race?.let { RuleCondition.HasRace(EntitySelector.Self, it) }
        )
        val condition = when (conditions.size) {
            0 -> RuleCondition.Always
            1 -> conditions.single()
            else -> RuleCondition.All(conditions)
        }
        previous = null
        previousMinion = null
        return EffectSyntax.RecruitMinion(count, condition, fromHand, name)
    }

    private fun noMinionsInDeck() {
        if (expect(FRIENDLY).text != "你的") fail("牌库条件需要己方牌库")
        expect(DECK)
        expect(IN)
        expect(NONE)
        expect(MINION)
        expect(CARD)
    }

    private fun summon(): EffectSyntax {
        var count = 1
        var explicitCount = false
        if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.kind == MEASURE) {
            count = number()
            explicitCount = true
            if (current.text !in setOf("个", "只", "条", "名", "匹")) fail("期望召唤数量单位")
            position++
        }
        if (count == 0) fail("召唤数量必须大于零")
        if (!battlegrounds && explicitCount && current.kind == DORMANT) return summonDormantSeed(count)
        if (current.text in setOf("它", "该随从") && tokens.getOrNull(position + 1)?.kind == OF &&
            tokens.getOrNull(position + 2)?.kind == COPY) {
            val source = target()
            position += 2
            if (explicitCount && count == 1 && type == "MINION" && abilityEvent == "DAMAGED" && source == self)
                return EffectSyntax.SelfCopy
            if (explicitCount && type == "SPELL" && abilityEvent in setOf("ATTACK_DECLARED", "CARD_RESOLVED") && source.type == TargetTypeEnum.EVENT_TARGET)
                return EffectSyntax.CopyTarget(source, count)
            if (!explicitCount || source.type != TargetTypeEnum.MINION || source.mode != TargetModeEnum.CHOSEN ||
                source.zones != setOf("PLAY") || !(type == "SPELL" && abilityKind == "onPlay" ||
                    type == "MINION" && abilityKind == "battlecry")) fail("复制需要指定一个战场随从并明确复制数量")
            return EffectSyntax.CopyTarget(source, count)
        }
        if (current.kind == SELF) {
            if (current.text != "本随从") fail("复制来源必须明确为本随从")
            position++
            expect(OF)
            if (!explicitCount && current.kind == NUMBER) {
                count = number()
                measure("个")
                explicitCount = true
            }
            expect(COPY)
            if (!explicitCount || count != 1) fail("本随从复制暂只支持明确的单个复制")
            if (type != "MINION" || abilityKind !in setOf("battlecry", "combo", "outcast", "onPlay", "triggered") ||
                abilityKind == "triggered" && abilityEvent !in setOf("TURN_ENDED", "DAMAGED", "TAVERN_COMBAT_STARTED")
            ) {
                fail("当前能力不支持召唤本随从的复制")
            }
            return EffectSyntax.SelfCopy
        }
        if (take(DESIRED)) {
            if (count != 1 || expect(RACE).text != "图腾") fail("选择召唤需要一个图腾")
            return EffectSyntax.SummonTotem(choose = true)
        }
        val another = !explicitCount && current.kind == OTHER && current.text == "另一个"
        if (another) position++
        val spec = cardReference(allowAllMinionTypes = true, allowDormancy = true)
        if (another && spec.requiresRelatedCard) fail("召唤另一个随从需要明确的随从名称")
        var diesAtTurnEnd = false
        if (current.kind == PERIOD && tokens.getOrNull(position + 1)?.kind == REFERENCE &&
            tokens.getOrNull(position + 2)?.kind == WILL) {
            position += 3
            expect(AT)
            expect(TURN)
            expect(END)
            expect(WHEN)
            expect(DEAD)
            diesAtTurnEnd = true
        }
        return EffectSyntax.Summon(spec, count, diesAtTurnEnd = diesAtTurnEnd)
    }

    private fun cardReference(
        stops: Set<TokenKindEnum> = emptySet(),
        allowAllMinionTypes: Boolean = false,
        allowDormancy: Boolean = false,
    ): CardReferenceSpec {
        var attack: Int? = null
        var health: Int? = null
        val allMinionTypes = allowAllMinionTypes && current.kind == HAVE &&
                tokens.getOrNull(position + 1)?.kind == ALL_MINION_TYPES
        if (allMinionTypes) {
            position += 2
            expect(OF)
            if (current.kind != NUMBER) fail("具有全部随从类型的引用需要明确的攻击力和生命值")
        }
        if (current.text == "{0}" && take(STATS_PLACEHOLDER) && type != "HERO_POWER") fail("属性占位符需要英雄技能来源")
        if (current.kind == NUMBER) {
            attack = number()
            expect(SLASH)
            health = number()
        }
        val dormantTurns = if (allowDormancy && attack != null && current.text == "并" &&
            tokens.getOrNull(position + 1)?.kind == DORMANT
        ) {
            position += 2
            val turns = number()
            if (turns <= 0) fail("休眠回合数必须为正数")
            expect(TURN)
            turns
        } else null
        val keywords = linkedSetOf<String>()
        if (attack != null && current.kind in setOf(COMMA, OF) && tokens.getOrNull(position + 1)?.text == "并" &&
            tokens.getOrNull(position + 2)?.kind == HAVE
        ) position++
        if (current.kind == JOIN && tokens.getOrNull(position + 1)?.kind == HAVE) position++
        var printedAbility: String? = null
        if (ADD_TO_HAND in stops && current.kind == HAVE && tokens.getOrNull(position + 1)?.kind == OPEN_QUOTE) {
            if (attack == null) fail("带能力引文的手牌引用需要明确的随从身材")
            position += 2
            val start = position
            if (current.kind !in setOf(BATTLECRY, DEATHRATTLE)) fail("随从引文需要战吼或亡语")
            position++
            expect(COLON)
            while (current.kind !in setOf(CLOSE_QUOTE, OPEN_QUOTE, EOF)) position++
            if (position == start + 2) fail("随从能力引文缺少效果")
            printedAbility = tokens.subList(start, position).joinToString("") { it.text }
            expect(CLOSE_QUOTE)
        } else if (take(HAVE)) {
            do {
                keywords += expect(KEYWORD).text
                if (current.kind != JOIN || current.text !in setOf("和", "与")) break
                position++
            } while (true)
        }
        if (printedAbility != null || dormantTurns != null) expect(OF) else take(OF)
        val nameStart = position
        val name = StringBuilder()
        while (current.kind !in stops + setOf(EOF, PERIOD, COMMA, JOIN, BATTLECRY, DEATHRATTLE, SEMICOLON, OR)) {
            name.append(current.text)
            position++
        }
        if (name.isEmpty()) fail("缺少召唤或变形随从名称")
        val description = name.toString()
        val races = when {
            attack == null -> emptySet()
            position == nameStart + 2 && tokens[nameStart].kind == RACE && tokens[nameStart + 1].kind == RACE -> {
                val first = minionRaces.getValue(tokens[nameStart].text)
                val second = minionRaces.getValue(tokens[nameStart + 1].text)
                if (first == second) fail("双种族引用需要两种不同的随从类型")
                setOf(first, second)
            }

            stops.isEmpty() && position == nameStart + 1 && tokens[nameStart].kind == RACE ->
                setOf(minionRaces.getValue(tokens[nameStart].text))

            else -> emptySet()
        }
        val generic = races.isNotEmpty() || description == "随从" || ADD_TO_HAND in stops &&
                (description == "随从牌" || description.endsWith("牌") && description.dropLast(1) in minionRaces)
        return CardReferenceSpec(
            description,
            attack,
            health,
            keywords,
            requiresRelatedCard = generic,
            dormantTurns = dormantTurns,
            allMinionTypes = allMinionTypes,
            printedAbility = printedAbility,
            races = races,
        )
    }

    private fun cardCostReduction(temporary: Boolean): EffectSyntax.Buff? {
        if (current.kind !in setOf(MAKE, YOU, FRIENDLY, OPPONENT, ENEMY, RANDOM)) return null
        val start = position
        val randomPrefix = take(RANDOM)
        take(MAKE)
        val side = when {
            take(BOTH_PLAYERS) -> TextSideEnum.ANY
            take(OPPONENT) || take(ENEMY) -> TextSideEnum.ENEMY
            take(YOU) || take(FRIENDLY) -> if (take(OPPONENT) || take(ENEMY)) TextSideEnum.ENEMY else TextSideEnum.FRIENDLY
            else -> { position = start; return null }
        }
        take(OF)
        val target = costReductionTarget(side, randomPrefix)
        take(OF)
        if (target == null || !take(COST) || current.kind != REDUCE) {
            position = start; return null
        }
        return EffectSyntax.Buff(remember(target), mapOf("COST" to costChange()), temporary)
    }

    private fun costReductionTarget(side: TextSideEnum, randomPrefix: Boolean): TargetSyntax? {
        if (tokens.getOrNull(position + 2)?.kind == HAND) {
            val mode = when {
                randomPrefix && current.number == 1 && tokens[position + 1].text == "张" -> TargetModeEnum.RANDOM
                !randomPrefix && current.kind == LEFTMOST && tokens[position + 1].kind == OF -> TargetModeEnum.LEFTMOST
                !randomPrefix && current.kind == RIGHTMOST && tokens[position + 1].kind == OF -> TargetModeEnum.RIGHTMOST
                else -> null
            }
            if (mode != null) {
                position += 3
                return TargetSyntax(TargetTypeEnum.CARD, side, mode, zones = setOf("HAND"))
            }
        }
        val entireZone = take(ALL)
        if (current.kind !in setOf(HAND, DECK)) return null
        val firstZone = tokens[position++].kind
        val otherZone = if (firstZone == HAND) DECK else HAND
        val zones = if (current.text == "和" && tokens.getOrNull(position + 1)?.kind == otherZone) {
            position += 2
            setOf(firstZone.name, otherZone.name)
        } else setOf(firstZone.name)
        take(IN)
        take(OF)
        val all = take(ALL) || entireZone
        val randomInHand = take(RANDOM)
        val count = if (current.kind == NUMBER && tokens.getOrNull(position + 1)?.text == "张") {
            val value = number()
            measure("张")
            value
        } else null
        val random = take(RANDOM) || randomPrefix || randomInHand
        val keywords = if (current.kind == DEATHRATTLE && tokens.getOrNull(position + 1)?.kind == CARD)
            setOf(tokens[position++].text) else emptySet()
        val filter = if (current.kind in setOf(RACE, SPELL, MINION, SCHOOL)) {
            val clause = tokens.drop(position).takeWhile { it.kind !in setOf(PERIOD, COMMA, JOIN, EOF) }
            if (clause.zipWithNext().none { (a, b) -> a.kind == COST && b.kind == REDUCE }) {
                return null
            }
            handCardFilter()
        } else { take(CARD); null }
        val cost = position + if (current.kind == OF) 1 else 0
        if (tokens.getOrNull(cost)?.kind != COST || tokens.getOrNull(cost + 1)?.kind != REDUCE) return null
        if ("DECK" in zones && (random || count != null)) fail("牌库减费需要全体范围")
        if (count != null && count < 1 || all && (random || count != null)) fail("手牌减费需要明确的数量或全体范围")
        if (count == 1 && !random && filter != HandCardFilterSyntax("SPELL") && abilityKind !in setOf("deathrattle", "triggered"))
            fail("单张手牌减费需要明确的随机选择")
        val mode = if (random || count != null) TargetModeEnum.RANDOM else TargetModeEnum.ALL
        return TargetSyntax(filter?.let { TargetTypeEnum.valueOf(it.type) } ?: TargetTypeEnum.CARD, side, mode,
            count ?: 1, zones = zones, keywords = keywords, race = filter?.race,
            statFilters = filter?.school?.let { listOf(StatFilterSyntax("SPELL_SCHOOL", StatComparisonEnum.EQUAL, it)) }.orEmpty())
    }

    private fun handCardFilter(): HandCardFilterSyntax {
        val cost = if (current.kind == COST) statFilter().also { expect(OF) } else null
        var race: club.xiaojiawei.hs.api.CardRaceEnum? = null
        var school: Int? = null
        val type = when {
            current.kind == SCHOOL -> {
                school = spellSchool()
                expect(SPELL)
                "SPELL"
            }
            take(SPELL) -> "SPELL"
            take(MINION) -> "MINION"
            take(RACE) -> {
                race = minionRaces.getValue(tokens[position - 1].text)
                "MINION"
            }
            else -> fail("手牌存在条件需要明确卡牌类型或种族")
        }
        expect(CARD)
        return HandCardFilterSyntax(type, race, school, cost)
    }

    private fun spellSchool(): Int = when (expect(SCHOOL).text) {
        "奥术" -> 1
        "火焰" -> 2
        "冰霜" -> 3
        "自然" -> 4
        "神圣" -> 5
        "暗影" -> 6
        "邪能" -> 7
        else -> fail("未知法术派系")
    }

    private fun statFilter(): StatFilterSyntax {
        val stat = when (tokens[position++].kind) {
            ARMOR -> "ARMOR"
            ATTACK -> "ATK"
            HEALTH -> "CURRENT_HEALTH"
            MAX_HEALTH -> "HEALTH"
            else -> "COST"
        }
        val comparison = when {
            take(LESS) -> StatComparisonEnum.LESS
            take(AT_MOST) -> StatComparisonEnum.AT_MOST
            take(GREATER) -> StatComparisonEnum.GREATER
            take(AT_LEAST) -> StatComparisonEnum.AT_LEAST
            take(EQUAL) -> StatComparisonEnum.EQUAL
            current.kind == PREPOSITION && current.text == "为" -> { position++; StatComparisonEnum.EQUAL }
            else -> fail("期望数值比较条件")
        }
        val parenthesized = take(OPEN_PAREN)
        val value = number()
        if (parenthesized) expect(CLOSE_PAREN)
        if (current.kind == MEASURE && current.text == "点") position++
        return StatFilterSyntax(stat, comparison, value)
    }

    private fun draw(side: TextSideEnum): List<EffectSyntax> {
        if (take(UNSPECIFIED_COUNT)) {
            if (side != TextSideEnum.FRIENDLY) fail("手牌数量比较需要由己方抽牌")
            expect(OF)
            expect(CARD)
            expect(COMMA)
            expect(UNTIL)
            expect(FRIENDLY)
            expect(HAND)
            expect(COUNT)
            expect(EQUAL_TO)
            expect(YOU)
            expect(ENEMY)
            expect(HAND)
            expect(COUNT)
            return listOf(EffectSyntax.DrawToOpponentHandSize)
        }
        val amount = if (current.kind == NUMBER) number().also { measure("张") } else null
        val ownDeck = current.kind == YOU || current.kind == FRIENDLY
        val costIndex = if (ownDeck) position + 1 else position
        if (!battlegrounds && tokens.getOrNull(costIndex)?.kind == COST && tokens.getOrNull(costIndex + 1)?.kind == COST_RANK) {
            position = costIndex
            return drawByCost(side, if (ownDeck) TextSideEnum.FRIENDLY else side, amount)
        }
        if (amount == null && current.kind !in setOf(COST, ATTACK, HEALTH, RACE)) fail("抽牌需要明确张数")
        val condition = when {
            current.kind in setOf(COST, ATTACK, HEALTH) -> {
                val filter = statFilter()
                val values = mutableListOf(filter.value)
                var alternative = false
                var conjunction = false
                while (current.kind in setOf(COMMA, OR) ||
                    current.kind == JOIN && current.text in setOf("和", "与", "以及", "并且")) {
                    if (filter.comparison != StatComparisonEnum.EQUAL) fail("数值枚举抽牌需要相等条件")
                    when {
                        take(OR) -> {
                            if (amount == null) fail("各抽一张不能使用数值择一条件")
                            alternative = true
                        }
                        take(JOIN) -> {
                            if (amount != null) fail("并列数值抽牌需要后置的各一张")
                            conjunction = true
                        }
                        else -> {
                            if (alternative || conjunction) fail("数值枚举的逗号必须位于连接词之前")
                            expect(COMMA)
                        }
                    }
                    val parenthesized = take(OPEN_PAREN)
                    values += number()
                    if (parenthesized) expect(CLOSE_PAREN)
                    if (current.kind == MEASURE && current.text == "点") position++
                }
                if (amount != null && values.size > 1 && !alternative) fail("数值枚举抽牌需要明确或关系")
                if (amount == null && filter.comparison != StatComparisonEnum.EQUAL) fail("各抽一张需要相等数值")
                expect(OF)
                val cardType = DrawFilterSyntax.Type(when {
                    take(SPELL) -> CardTypeEnum.SPELL
                    take(MINION) -> CardTypeEnum.MINION
                    take(WEAPON) -> CardTypeEnum.WEAPON
                    else -> fail("数值筛选抽牌需要明确卡牌类型")
                })
                if (filter.stat == "CURRENT_HEALTH" && cardType.type != CardTypeEnum.MINION) fail("按生命值抽牌需要随从牌")
                val conditions = values.map { DrawFilterSyntax.Stat(filter.copy(value = it)) }
                if (amount == null) {
                    expect(CARD)
                    expect(EACH)
                    if (number() != 1) fail("各项数值筛选暂只支持一张")
                    measure("张")
                    previous = null
                    previousMinion = null
                    return conditions.map { predicate ->
                        EffectSyntax.DrawFiltered(DrawFilterSyntax.All(listOf(cardType, predicate)), side)
                    }
                }
                val condition = conditions.singleOrNull() ?: DrawFilterSyntax.AnyOf(conditions)
                DrawFilterSyntax.All(listOf(cardType, condition))
            }

            current.kind in setOf(OVERLOAD, COMBO, OUTCAST) && tokens.getOrNull(position + 1)?.kind == CARD -> {
                val keyword = tokens[position++].kind
                DrawFilterSyntax.Keyword(if (keyword == OVERLOAD) "HAS_OVERLOAD" else keyword.name)
            }
            current.kind in setOf(HAVE, KEYWORD, BATTLECRY, DEATHRATTLE, OVERLOAD, SPELL_POWER, CANT_ATTACK) -> {
                val qualified = take(HAVE)
                val keywords = mutableListOf<DrawFilterSyntax.Keyword>()
                var alternative: Boolean? = null
                do {
                    val name = current.text
                    if (name !in cardKeywordTags) fail("抽牌关键字缺少对应筛选机制")
                    position++
                    keywords += DrawFilterSyntax.Keyword(cardKeywordTags.getValue(name))
                    val nextAlternative = when {
                        current.kind == OR -> true
                        current.kind == JOIN && current.text in setOf("和", "与", "以及", "并且") -> false
                        else -> break
                    }
                    if (alternative != null && alternative != nextAlternative) fail("关键字筛选不支持混合并列与择一条件")
                    alternative = nextAlternative
                    position++
                } while (true)
                if (qualified) expect(OF) else take(OF)
                expect(MINION)
                val type = DrawFilterSyntax.Type(CardTypeEnum.MINION)
                val filters = if (alternative == true) listOf(DrawFilterSyntax.AnyOf(keywords)) else keywords
                DrawFilterSyntax.All(listOf(type) + filters)
            }
            current.kind == SCHOOL -> {
                val schools = mutableListOf(spellSchool())
                while (take(OR)) schools += spellSchool()
                expect(SPELL)
                val predicates = schools.map { DrawFilterSyntax.School(it) }
                val school = predicates.singleOrNull() ?: DrawFilterSyntax.AnyOf(predicates)
                DrawFilterSyntax.All(listOf(DrawFilterSyntax.Type(CardTypeEnum.SPELL), school))
            }

            take(SECRET) -> DrawFilterSyntax.All(listOf(DrawFilterSyntax.Type(CardTypeEnum.SPELL), DrawFilterSyntax.Keyword("SECRET")))
            take(SPELL) -> DrawFilterSyntax.Type(CardTypeEnum.SPELL)
            take(WEAPON) -> DrawFilterSyntax.Type(CardTypeEnum.WEAPON)
            take(MINION) -> DrawFilterSyntax.Type(CardTypeEnum.MINION)
            current.kind == RACE && amount != null && amount != 1 -> {
                val race = minionRaces.getValue(expect(RACE).text)
                if (amount == 2 && race == CardRaceEnum.DEMON) fail("抽两张恶魔牌需要确认候选不足时的补牌效果")
                DrawFilterSyntax.Race(race)
            }
            current.kind == RACE -> {
                val races = mutableListOf<CardRaceEnum>()
                do {
                    races += minionRaces.getValue(expect(RACE).text)
                    expect(CARD)
                    if ((current.kind == COMMA || current.kind == JOIN && current.text in setOf("和", "与", "以及", "并且")) &&
                        tokens.getOrNull(position + 1)?.kind == RACE) {
                        position++
                    } else break
                } while (true)
                if (amount == null) {
                    expect(EACH)
                    if (number() != 1) fail("各项种族筛选暂只支持一张")
                    measure("张")
                }
                previous = null
                previousMinion = null
                val modifier = if (races.size == 1) handCardModifier(1, CardTypeEnum.MINION, drawnCard) else null
                return races.map { race ->
                    EffectSyntax.DrawFiltered(DrawFilterSyntax.Race(race), side, listOfNotNull(modifier))
                }
            }
            else -> null
        }
        expect(CARD)
        val count = amount ?: fail("抽牌需要明确张数")
        val cardType = when (condition) {
            is DrawFilterSyntax.Type -> condition.type
            is DrawFilterSyntax.Race -> CardTypeEnum.MINION
            is DrawFilterSyntax.All -> condition.filters.filterIsInstance<DrawFilterSyntax.Type>().singleOrNull()?.type
            else -> null
        }
        val modifier = handCardModifier(count, cardType, drawnCard)
        if (condition == null) return listOf(EffectSyntax.Draw(count, side, listOfNotNull(modifier)))
        if (count <= 0) fail("筛选抽牌数量必须为正数")
        previous = null
        previousMinion = null
        val afterDraw = modifier ?: if (count == 1) drawnCardEffect() else null
        val draw = EffectSyntax.DrawFiltered(condition, side, listOfNotNull(afterDraw))
        return listOf(if (count == 1) draw else EffectSyntax.Repeat(count, draw).also(repeatedFilteredDraws::add))
    }

    private fun drawByCost(side: TextSideEnum, deckSide: TextSideEnum, leadingCount: Int?): List<EffectSyntax> {
        expect(COST)
        fun rank() = if (expect(COST_RANK).text == "最低") DrawCostRankEnum.LOWEST else DrawCostRankEnum.HIGHEST
        val ranks = mutableListOf(rank())
        if (current.text == "和" && take(JOIN)) {
            val second = rank()
            if (second == ranks.single()) fail("并列费用档位必须不同")
            ranks += second
        }
        expect(OF)
        val count = when {
            current.kind != NUMBER -> leadingCount ?: 1
            leadingCount != null -> fail("抽牌张数重复")
            else -> number().also { measure("张") }
        }
        if (count < 1 || ranks.size > 1 && count != 1) fail("费用排序抽牌的张数无效")
        val condition = when {
            take(MINION) -> DrawFilterSyntax.Type(CardTypeEnum.MINION)
            take(SPELL) -> DrawFilterSyntax.Type(CardTypeEnum.SPELL)
            take(WEAPON) -> DrawFilterSyntax.Type(CardTypeEnum.WEAPON)
            current.kind == RACE -> DrawFilterSyntax.Race(minionRaces.getValue(expect(RACE).text))
            else -> DrawFilterSyntax.AnyCard
        }
        expect(CARD)
        previous = null
        previousMinion = null
        val cardType = if (condition is DrawFilterSyntax.Race) CardTypeEnum.MINION else (condition as? DrawFilterSyntax.Type)?.type
        val modifier = if (count == 1 && ranks.size == 1) {
            handCardModifier(1, cardType, drawnCard) ?: summonAtDrawnCost()
        } else null
        return ranks.map { rank ->
            val draw = EffectSyntax.DrawFiltered(condition, side, listOfNotNull(modifier), costRank = rank, deckSide = deckSide)
            if (count == 1) draw else EffectSyntax.Repeat(count, draw)
        }
    }

    private fun additionalFinale(previousAbility: AbilitySyntax?): EffectSyntax {
        position++
        val prior = previousAbility?.takeIf { it.kind in setOf("battlecry", "onPlay") }?.effects?.singleOrNull()
        val discover = take(DISCOVER)
        if (!discover) expect(SUMMON)
        val count = number()
        if (count <= 0) fail("追加数量必须为正数")
        measure(if (discover) "张" else "个")
        if (current.kind !in setOf(PERIOD, EOF)) fail("追加效果需要明确的数量和句末")
        return when {
            discover && prior is EffectSyntax.Discover && prior.afterDiscover.isEmpty() -> prior.copy(count = count)
            !discover && prior is EffectSyntax.RecruitMinion -> prior.copy(count = count)
            else -> fail("追加效果需要与前一项发现或召唤一致")
        }
    }

    private fun summonAtDrawnCost(): EffectSyntax.SummonRandomMinion? {
        val start = position
        if ((take(COMMA) || take(PERIOD)) && takeSameCostSummon())
            return EffectSyntax.SummonRandomMinion(null, costValue = IntValue.Tag(Effect.Draw.DRAWN_CARD, "COST"))
        position = start
        return null
    }

    private fun takeSameCostSummon(): Boolean {
        if (current.kind != RANDOM || tokens.getOrNull(position + 1)?.kind != SUMMON ||
            tokens.getOrNull(position + 4)?.kind != SAME_COST) return false
        position += 2
        if (number() != 1) fail("同费召唤需要单个随从")
        measure("个")
        expect(SAME_COST)
        expect(OF)
        expect(MINION)
        return true
    }

    private fun drawnCardCondition(): RuleCondition? {
        val begin = position
        if (!take(IF)) return null
        take(REFERRED_CARD)
        if (take(IS)) {
            val filter = when {
                current.kind == RACE -> DrawFilterSyntax.Race(minionRaces.getValue(tokens[position++].text))
                current.kind == SCHOOL -> {
                    val school = spellSchool()
                    if (take(SPELL)) DrawFilterSyntax.School(school) else null
                }
                take(SPELL) -> DrawFilterSyntax.Type(CardTypeEnum.SPELL)
                take(MINION) -> DrawFilterSyntax.Type(CardTypeEnum.MINION)
                take(WEAPON) -> DrawFilterSyntax.Type(CardTypeEnum.WEAPON)
                else -> null
            }
            if (filter != null && take(CARD) && take(COMMA)) {
                if (current.kind == JOIN && current.text == "则") position++
                return drawCondition(filter)
            }
        }
        position = begin
        return null
    }

    private fun handCardModifier(count: Int, cardType: CardTypeEnum?, recipient: TargetSyntax): EffectSyntax? {
        val begin = position
        val separated = take(COMMA) || take(PERIOD)
        val joined = current.kind == JOIN && current.text in setOf("并", "并且")
        if (joined) position++
        if (!separated && !joined) return null
        val condition = if (recipient == drawnCard && count == 1) drawnCardCondition() else null
        val target = condition?.let { recipient.copy(condition = it) } ?: recipient
        val discovered = recipient.type == TargetTypeEnum.DISCOVERED_CARD
        val temporary = discovered && take(TEMPORARY)
        if (temporary) take(COMMA)
        val namedCard = count == 1 && take(REFERRED_CARD)
        if (!namedCard) take(MAKE)
        val card = namedCard || current.text == "其" && take(REFERENCE)
        if (card && cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.WEAPON) && take(GAIN)) {
            expect(PLUS)
            val attack = number()
            expect(SLASH)
            val buff = statPair(target, attack, temporary, weapon = cardType == CardTypeEnum.WEAPON)
            if (current.kind == JOIN && current.text in setOf("和", "与", "以及")) fail("手牌还有未解析的并列增益")
            return buff
        }
        if (!card || namedCard && !take(OF) || !take(COST) || !take(REDUCE)) {
            position = begin
            return null
        }
        val parenthesized = take(OPEN_PAREN)
        val amount = number()
        if (parenthesized) expect(CLOSE_PAREN)
        measure("点")
        if (count <= 0 || amount <= 0) fail("手牌减费需要正数张数和减费值")
        return EffectSyntax.Buff(target, mapOf("COST" to -amount), temporary)
    }

    private fun drawnCardEffect(): EffectSyntax? {
        val begin = position
        if (!take(PERIOD) && !take(COMMA)) return null
        if (current.kind == IF && tokens.getOrNull(position + 1)?.kind == REFERENCE &&
            tokens.getOrNull(position + 2)?.kind == ATTACK) {
            position += 2
            val filter = statFilter()
            expect(COMMA)
            expect(MAKE)
            expect(REFERENCE)
            expect(GAIN)
            expect(PLUS)
            val health = number()
            expect(HEALTH)
            if (expect(JOIN).text != "并") fail("期望同时赋予生命值和英雄护甲")
            expect(GAIN)
            val armor = gain(owner, temporary = false).singleOrNull() as? EffectSyntax.Armor
                ?: fail("期望获得英雄护甲")
            val buff = EffectSyntax.Buff(drawnCard, mapOf("HEALTH" to health), temporary = false)
            return EffectSyntax.StatConditional(drawnCard, filter, listOf(buff, armor))
        }
        if (current.kind == JOIN && current.text == "并") position++
        val heal = current.kind == PREPOSITION && current.text == "为"
        val completePrefix = if (heal) {
            position++
            take(FRIENDLY) && take(HERO) && take(HEAL)
        } else take(GAIN)
        if (completePrefix && take(EQUAL_TO) && take(REFERENCE) && take(COST) && take(OF)) {
            val cost = AmountSyntax.Attribute(drawnCard, "COST")
            if (heal && take(HEALTH)) return EffectSyntax.Heal(owner, cost)
            if (!heal && take(ARMOR)) return EffectSyntax.Armor(cost)
        }
        position = begin
        return null
    }

    private fun rewardsForEachTier(randomPrefix: Boolean): List<EffectSyntax> {
        val tiers = mutableListOf(number())
        while (take(COMMA) || current.text == "和" && take(JOIN)) tiers += number()
        if (tiers.any { it < 1 }) fail("奖励随从的酒馆等级必须为正数")
        expect(OF)
        if (!randomPrefix) expect(RANDOM)
        expect(MINION)
        expect(CARD)
        expect(EACH)
        val count = number()
        if (count < 1) fail("各等级的奖励数量必须为正数")
        measure("张")
        return tiers.map { EffectSyntax.GainRandomTavernCard(IntValue.Constant(count), CardTypeEnum.MINION, IntValue.Constant(it), null, null, false) }
    }

    private fun takeAdjacentDamage(): Boolean {
        val conjunction = if (current.kind == COMMA) position + 1 else position
        if (tokens.getOrNull(conjunction)?.text != "并" || tokens.getOrNull(conjunction + 1)?.text != "对" ||
            tokens.getOrNull(conjunction + 2)?.text != "其" || tokens.getOrNull(conjunction + 3)?.kind != ADJACENT
        ) return false
        position = conjunction + 4
        take(OF)
        expect(MINION)
        expect(DAMAGE)
        return true
    }

    private fun damageWithHero(target: TargetSyntax): EffectSyntax {
        val side = when {
            takePhrase("和你的英雄") -> TextSideEnum.FRIENDLY
            takePhrase("和敌方英雄") -> TextSideEnum.ENEMY
            else -> fail("并列伤害需要明确受伤的英雄")
        }
        val distinctTarget = when (target.type) {
            TargetTypeEnum.MINION -> true
            TargetTypeEnum.CHARACTER -> target.side != TextSideEnum.ANY && target.side != side
            else -> false
        }
        if (target.mode != TargetModeEnum.CHOSEN || !distinctTarget) {
            fail("并列伤害需要选择一个与该英雄不同的目标")
        }
        take(EACH)
        expect(DAMAGE)
        val hit = damage(target) as? EffectSyntax.Damage ?: fail("并列目标需要相同的直接伤害")
        return EffectSyntax.DamageWithHero(hit, side)
    }

    private fun targetedDamage(target: TargetSyntax): EffectSyntax {
        val includesAdjacent = take(INCLUDE_ADJACENT)
        expect(DAMAGE)
        val hit = damage(target)
        if (!includesAdjacent && hit is EffectSyntax.Damage && target.mode == TargetModeEnum.RANDOM &&
            target.type == TargetTypeEnum.MINION && current.kind == COMMA && takePhrase("，并使其冻结")
        ) {
            val minions = target.copy(excludeDormantAndUntouchable = true)
            return EffectSyntax.BindTargets(
                minions,
                listOf(hit.copy(target = minions), EffectSyntax.Keyword(minions, "FROZEN"))
            )
        }
        if (!includesAdjacent && !takeAdjacentDamage()) return hit
        if (target.type != TargetTypeEnum.MINION || target.mode != TargetModeEnum.CHOSEN || target.zones != setOf("PLAY"))
            fail("相邻伤害需要指定单个战场随从")
        if (hit !is EffectSyntax.Damage) fail("相邻伤害需要直接伤害")
        val adjacent = if (includesAdjacent) hit else damage(target) as? EffectSyntax.Damage ?: fail("相邻伤害需要直接伤害")
        return EffectSyntax.DamageWithAdjacent(target, hit.amount, adjacent.amount)
    }

    private fun receivedDamage(target: TargetSyntax): EffectSyntax {
        if (current.kind == ALTERNATIVE && tokens.getOrNull(position + 1)?.text == "点" &&
            tokens.getOrNull(position + 2)?.kind == FATIGUE_DAMAGE) position += 2
        if (!take(FATIGUE_DAMAGE)) return damage(target)
        if (target != TargetSyntax(TargetTypeEnum.HERO, target.side)) fail("疲劳伤害需要明确的玩家英雄")
        val times = if (current.kind == COMMA && tokens.getOrNull(position + 1)?.kind == HURT) {
            position += 2
            number().also {
                if (it <= 0) fail("疲劳伤害轮数必须为正数")
                expect(TIMES)
            }
        } else 1
        val reward = when {
            target != owner || times != 1 -> null
            type == "MINION" && abilityKind == "battlecry" && takePhrase("。获得等量的攻击力和生命值") -> FatigueRewardSyntax.GainStats
            type == "SPELL" && takePhrase("。对所有敌人造成等量的伤害") -> FatigueRewardSyntax.DamageEnemies
            type == "MINION" && abilityKind == "battlecry" && takePhrase("。召唤相同数量的") -> FatigueRewardSyntax.Summon(cardReference())
            else -> null
        }
        return EffectSyntax.Fatigue(target.side, times, reward)
    }

    private fun takePhrase(text: String): Boolean {
        val words = CardTextLexer.tokenize(text).dropLast(1)
        if (!words.indices.all { tokens.getOrNull(position + it)?.text == words[it].text }) return false
        position += words.size
        return true
    }

    private fun damage(target: TargetSyntax? = null): EffectSyntax {
        if (target != null && target.zones != setOf("PLAY")) fail("伤害效果需要战场目标")
        val fixed = castsWhenDrawn && current.kind == NUMBER && !current.text.startsWith('$')
        val amount = if (abilityEvent == "DAMAGED" && take(SAME_AMOUNT)) {
            take(OF)
            AmountSyntax.EventAmount
        } else amount()
        if (amount is AmountSyntax.Constant && (take(RANGE_END) || take(MINUS))) {
            val maximum = number()
            if (maximum < amount.value) fail("伤害上限不能小于下限")
            measure("点")
            expect(DAMAGE_UNIT)
            return EffectSyntax.DamageRange(target ?: chosen(TargetSyntax(TargetTypeEnum.CHARACTER)), amount.value, maximum)
        }
        if (amount is AmountSyntax.Constant) measure("点")
        expect(DAMAGE_UNIT)
        if (current.kind == COMMA && tokens.getOrNull(position + 1)?.kind == RANDOM &&
            tokens.getOrNull(position + 2)?.kind == DISTRIBUTE) {
            if (target != null) {
                position += 2
                fail("随机分配总伤害不能同时指定单体伤害目标")
            }
            position += 3
            val targets = target(selectable = false)
            expect(ON)
            if (targets.mode != TargetModeEnum.ALL || targets.type !in setOf(TargetTypeEnum.MINION, TargetTypeEnum.CHARACTER) || targets.zones != setOf("PLAY")) {
                fail("随机分配需要随从或角色集合")
            }
            return EffectSyntax.SplitDamage(targets, amount)
        }
        val hit = EffectSyntax.Damage(target ?: chosen(TargetSyntax(TargetTypeEnum.CHARACTER)), amount, fixed)
        if (type == "SPELL" && target == TargetSyntax(TargetTypeEnum.MINION) &&
            current.number == 2 && tokens.getOrNull(position + 1)?.kind == TIMES
        ) {
            position += 2
            return EffectSyntax.Repeat(2, hit)
        }
        return hit
    }

    private fun heal(target: TargetSyntax): EffectSyntax {
        if (target.zones != setOf("PLAY")) fail("治疗效果需要战场目标")
        if (take(ALL)) {
            expect(HEALTH)
            return EffectSyntax.HealFully(target)
        }
        val amount = amount()
        if (amount is AmountSyntax.Constant) measure("点")
        expect(HEALTH)
        return EffectSyntax.Heal(target, amount)
    }

    private fun takeFriendlyHandSize(): Boolean {
        if (current.kind !in setOf(YOU, FRIENDLY) || tokens.getOrNull(position + 1)?.kind != HAND ||
            tokens.getOrNull(position + 2)?.kind != COUNT
        ) return false
        position += 3
        return true
    }

    private fun amount(allowWeapon: Boolean = false): AmountSyntax {
        if (!take(EQUAL_TO)) return AmountSyntax.Constant(number())
        if (takeFriendlyHandSize()) {
            take(OF)
            return AmountSyntax.FriendlyHandSize
        }
        val savedPrevious = previous
        val savedMinion = previousMinion
        val subject = if (current.kind in setOf(FRIENDLY, YOU) && tokens.getOrNull(position + 1)?.kind == ARMOR) {
            position++
            owner
        } else target(equippedWeapon = allowWeapon)
        previous = savedPrevious
        previousMinion = savedMinion
        if (subject.mode == TargetModeEnum.RANDOM || subject.mode == TargetModeEnum.ALL &&
            subject.type in setOf(TargetTypeEnum.MINION, TargetTypeEnum.CHARACTER)) fail("数值来源必须是同一个确定目标")
        take(OF)
        val amount = when {
            take(ATTACK) -> AmountSyntax.Attribute(subject, "ATK")
            take(ARMOR) -> AmountSyntax.Attribute(subject, "ARMOR")
            take(MAX_HEALTH) -> AmountSyntax.Attribute(subject, "HEALTH")
            take(HEALTH) -> AmountSyntax.CurrentHealth(subject)
            take(COST) -> {
                if (abilityEvent != "CARD_PLAYED" || subject.type != TargetTypeEnum.EVENT_TARGET || battlegrounds)
                    fail("法力值消耗需要引用正在打出的构筑卡牌")
                AmountSyntax.EventAmount
            }
            else -> fail("期望攻击力、护甲值、生命值或法力值消耗")
        }
        take(OF)
        return amount
    }

    private fun grantedDeathrattle(): List<EffectSyntax> {
        expect(DEATHRATTLE)
        expect(COLON)
        abilityKind = "deathrattle"
        val start = current
        val body = sequence()
        expect(EOF)
        if (body.isEmpty()) throw CardSyntaxException(start, "亡语引文缺少效果")
        if (body.any { effect ->
                when (effect) {
                    EffectSyntax.ResummonBearer, is EffectSyntax.Draw, is EffectSyntax.RecruitMinion, is EffectSyntax.SummonRandomMinion -> false
                    is EffectSyntax.Summon -> effect.count != 1 || effect.side != TextSideEnum.FRIENDLY || effect.diesAtTurnEnd
                    is EffectSyntax.Damage -> effect.amount !is AmountSyntax.Constant
                    is EffectSyntax.Heal -> effect.target.type != TargetTypeEnum.HERO || effect.amount !is AmountSyntax.Constant
                    is EffectSyntax.Buff -> effect.temporary || effect.target.type != TargetTypeEnum.MINION ||
                        effect.target.zones != setOf("PLAY") || effect.stats.keys != setOf("ATK", "HEALTH")
                    else -> true
                }
            }) throw CardSyntaxException(start, "此效果不支持作为授予随从的亡语")
        return body
    }

    private fun heroAttackThisTurn(outerTemporary: Boolean): List<EffectSyntax> {
        if (expect(TEMPORARY).text == "本回合" && expect(IN).text != "中") fail("期望本回合中的攻击力")
        expect(OF)
        expect(PLUS)
        val attack = number()
        expect(ATTACK)
        val buff = EffectSyntax.Buff(owner, mapOf("ATK" to attack), temporary = true)
        if (current.kind in setOf(PERIOD, EOF)) return listOf(buff)
        take(COMMA)
        if (expect(JOIN).text !in setOf("并", "并且")) fail("英雄后续增益需要明确的获得效果")
        expect(GAIN)
        return listOf(buff) + gain(owner, outerTemporary)
    }

    private fun statPair(target: TargetSyntax, attack: Int, temporary: Boolean, weapon: Boolean): EffectSyntax.Buff {
        val negative = take(MINUS)
        take(PLUS)
        val second = number() * if (negative) -1 else 1
        if (weapon && (temporary || attack <= 0 || second <= 0)) fail("武器双属性增益需要永久的正数攻耐")
        val stat = if (weapon) DURABILITY else HEALTH
        readStatReminder(attack, second, stat)
        return EffectSyntax.Buff(target, mapOf("ATK" to attack, stat.name to second), temporary)
    }

    private fun permanentTavernGain(target: TargetSyntax, temporary: Boolean): List<EffectSyntax> {
        if (!battlegrounds || temporary || target.inTavern || target.zones != setOf("PLAY") ||
            !(target.type == TargetTypeEnum.MINION || target == self && type == "MINION" || isTavernEventMinion(target))) {
            fail("永久增益需要酒馆战场随从")
        }
        val buffs = gain(target, temporary = false)
        if (buffs.any { when (it) {
                is EffectSyntax.Buff -> it.stats.keys.any { tag -> tag !in setOf("ATK", "HEALTH") }
                is EffectSyntax.ScriptStatBuff, is EffectSyntax.Keyword -> false
                else -> true
            } }) fail("永久增益需要随从属性或关键字")
        return listOf(EffectSyntax.PermanentTavernGain(buffs))
    }

    private fun isTavernEventMinion(target: TargetSyntax) = battlegrounds && abilityEvent in setOf("ATTACKED", "DIVINE_SHIELD_LOST") &&
            target.type == TargetTypeEnum.EVENT_TARGET

    private fun gain(target: TargetSyntax, temporary: Boolean, implicitRecipient: Boolean = false): List<EffectSyntax> {
        if (abilityEvent == "OVERHEALED" && target.type == TargetTypeEnum.EVENT_TARGET && take(SAME_AMOUNT)) {
            expect(OF)
            expect(EXTRA)
            expect(HEALTH)
            return listOf(EffectSyntax.ScriptStatBuff(target, null, IntValue.EventAmount, temporary))
        }
        if (take(SELECTED_MINION)) {
            val source = explicitSelection
            if (!battlegrounds || type != "SPELL" || source?.type != TargetTypeEnum.MINION || !source.inTavern ||
                target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY")) fail("引用属性需要先选定酒馆中的随从")
            expect(OF)
            val doubled = current.text == "双倍" && take(DOUBLE_STAT)
            expect(MINION_STATS)
            val selected = EntitySelector.Chosen("target")
            val health = IntValue.Add(IntValue.Tag(selected, "HEALTH"),
                IntValue.Multiply(IntValue.Constant(-1), IntValue.Tag(selected, "DAMAGE")))
            fun amount(value: IntValue) = if (doubled) IntValue.Multiply(IntValue.Constant(2), value) else value
            return listOf(EffectSyntax.ScriptStatBuff(target, amount(IntValue.Tag(selected, "ATK")), amount(health), temporary))
        }
        if (take(UNTIL_NEXT_TURN)) {
            if (!battlegrounds || temporary) fail("下次招募前的关键字需要酒馆阶段")
            expect(OF)
            return listOf(EffectSyntax.UntilNextRecruit(listOf(EffectSyntax.Keyword(target, expect(KEYWORD).text))))
        }
        if (triggerRace != null && abilityEvent == "CARD_RESOLVED" && current.kind == EQUAL_TO &&
            tokens.getOrNull(position + 1)?.text == "该" && tokens.getOrNull(position + 2)?.kind == RACE) {
            position += 2
            if (minionRaces[expect(RACE).text] != triggerRace || target.type != TargetTypeEnum.MINION)
                fail("等级增益需要对应打出的随从类型和随从目标")
            expect(TAVERN_TIER)
            expect(OF)
            expect(MINION_STATS)
            val tier = IntValue.LastKnownTargetTag("TECH_LEVEL")
            return listOf(EffectSyntax.ScriptStatBuff(target, tier, tier, temporary))
        }
        val transaction = battlegrounds && !temporary && abilityEvent in setOf("MINION_SOLD", "TAVERN_CARD_BOUGHT")
        val eventRecipient = tradedMinion == TargetTypeEnum.EVENT_TARGET && previous?.type == TargetTypeEnum.EVENT_TARGET && target == self
        if (transaction && eventRecipient && current.kind == EQUAL_TO &&
            tokens.getOrNull(position + 1)?.text == "其" && tokens.getOrNull(position + 2)?.kind == TAVERN_TIER) {
            position += 3
            val multiplier = if (current.kind == NUMBER) {
                val count = number()
                if (count < 1 || current.text != "倍") fail("交易随从的等级倍数需要正整数")
                position++
                count
            } else 1
            expect(OF)
            expect(MINION_STATS)
            val tier = IntValue.LastKnownTargetTag("TECH_LEVEL")
            val amount = if (multiplier == 1) tier else IntValue.Multiply(tier, IntValue.Constant(multiplier))
            return listOf(EffectSyntax.ScriptStatBuff(target, amount, amount, false))
        }
        val soldSelf = tradedMinion == TargetTypeEnum.SELF && current.kind == SELF && current.text == "本随从"
        val refersToFood = battlegrounds && !temporary && abilityEvent == "TAVERN_MINION_CONSUMED" && target == self
        if (transaction && soldSelf || (transaction && eventRecipient || refersToFood) && current.kind == REFERENCE && current.text == "其") {
            position++
            if (soldSelf) expect(OF)
            val doubled = current.text == "双倍" && take(DOUBLE_STAT)
            expect(MINION_STATS)
            val attack = IntValue.LastKnownTargetTag("ATK")
            val health = IntValue.Add(IntValue.LastKnownTargetTag("HEALTH"),
                IntValue.Multiply(IntValue.Constant(-1), IntValue.LastKnownTargetTag("DAMAGE")))
            fun amount(value: IntValue) = if (doubled) IntValue.Multiply(IntValue.Constant(2), value) else value
            val recipient = if (soldSelf && target.type == TargetTypeEnum.MINION) target.copy(excludeDormantAndUntouchable = true) else target
            return listOf(EffectSyntax.ScriptStatBuff(recipient, amount(attack), amount(health), false))
        }
        val armorTarget = if (implicitRecipient && target == self) owner else target
        if (current.kind in setOf(NUMBER, STATS_PLACEHOLDER) && tokens.getOrNull(position + 1)?.kind == TIMES &&
            tokens.getOrNull(position + 2)?.kind == FREE) {
            val recruitTiming = abilityKind in setOf("onPlay", "battlecry") || abilityEvent == "CARD_RESOLVED"
            if (!battlegrounds || armorTarget != owner || temporary || !recruitTiming) {
                fail("免费刷新需要在招募时授予己方玩家")
            }
            val count = scriptStatValue()
            expect(TIMES)
            expect(FREE)
            expect(TAVERN_REFRESH)
            return listOf(EffectSyntax.GainFreeRefreshes(count))
        }
        if (current.kind in setOf(NUMBER, STATS_PLACEHOLDER) && tokens.getOrNull(position + 1)?.kind == GOLD) {
            if (!battlegrounds || armorTarget != owner || temporary) fail("铸币效果需要酒馆玩家作为接收方")
            val amount = scriptStatValue()
            expect(GOLD)
            return listOf(EffectSyntax.GainGold(amount))
        }
        if (take(OPEN_QUOTE)) {
            if (take(CLEAVE)) {
                if (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY")) fail("顺劈赋予需要战场随从")
                take(PERIOD)
                expect(CLOSE_QUOTE)
                return listOf(EffectSyntax.Keyword(target, "顺劈", temporary))
            }
            if (temporary || target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY")) {
                fail("亡语赋予需要永久的战场随从目标")
            }
            val start = position
            while (current.kind != CLOSE_QUOTE) {
                if (current.kind == EOF) fail("亡语引文缺少结束引号")
                if (current.kind == OPEN_QUOTE) fail("嵌套引文尚未支持")
                position++
            }
            val end = current
            val nested = CardTextGrammar(tokens.subList(start, position) + CardToken(EOF, "", end.offset), "MINION")
                .grantedDeathrattle()
            expect(CLOSE_QUOTE)
            return listOf(EffectSyntax.GrantDeathrattle(target, nested))
        }
        val effects = mutableListOf<EffectSyntax>()
        if (current.kind == EQUAL_TO) {
            if (battlegrounds && tokens.getOrNull(position + 1)?.kind == CURRENT_TAVERN_TIER) {
                if (target.type != TargetTypeEnum.MINION && !(target == self && type == "MINION")) fail("酒馆等级属性增益需要随从目标")
                position += 2
                val multiplier = if (current.kind == NUMBER) {
                    val count = number()
                    if (count <= 0 || current.text != "倍") fail("酒馆等级倍数需要正整数")
                    position++
                    count
                } else if (current.text == "双倍" && take(DOUBLE_STAT)) 2 else 1
                expect(OF)
                val attack = current.kind in setOf(MINION_STATS, ATTACK)
                val health = current.kind in setOf(MINION_STATS, HEALTH)
                if (!attack && !health) fail("酒馆等级增益需要攻击力、生命值或属性值")
                position++
                val tier = if (multiplier == 1) IntValue.CurrentTavernTier
                    else IntValue.Multiply(IntValue.CurrentTavernTier, IntValue.Constant(multiplier))
                return listOf(EffectSyntax.ScriptStatBuff(target, if (attack) tier else null, if (health) tier else null, temporary))
            }
            if (type == "MINION" && abilityKind == "battlecry" && target == self && !temporary &&
                tokens.getOrNull(position + 1)?.kind == FRIENDLY && tokens.getOrNull(position + 2)?.kind == WEAPON) {
                val attack = amount(allowWeapon = true)
                if (attack != AmountSyntax.Attribute(equippedWeapon, "ATK")) fail("战吼需要己方装备武器的攻击力")
                expect(ATTACK)
                return listOf(EffectSyntax.PresenceConditional(equippedWeapon, false, listOf(EffectSyntax.AttackBuff(self, attack))))
            }
            val amount = amount()
            expect(ARMOR)
            if (armorTarget != owner) fail("动态护甲接收者必须是己方英雄")
            return listOf(EffectSyntax.Armor(amount))
        }
        do {
            if (take(SPELL_POWER)) {
                if (target.type != TargetTypeEnum.MINION && !(target.type == TargetTypeEnum.SELF && type == "MINION")) {
                    fail("法术伤害增益需要明确的随从目标")
                }
                expect(PLUS)
                effects += EffectSyntax.Buff(target, mapOf("SPELLPOWER" to number()), temporary)
            } else if (current.kind == KEYWORD) {
                effects += EffectSyntax.Keyword(target, tokens[position++].text, temporary)
            } else if (battlegrounds && current.kind == PLUS && tokens.getOrNull(position + 1)?.kind == STATS_PLACEHOLDER) {
                if (target.type !in setOf(
                        TargetTypeEnum.MINION,
                        TargetTypeEnum.SPELL_TARGET
                    ) && !(target == self && type == "MINION") && !isTavernEventMinion(target)
                ) {
                    fail("酒馆攻血参数需要随从目标")
                }
                expect(PLUS)
                val value = scriptStatValue()
                effects += when {
                    take(SLASH) -> {
                        expect(PLUS)
                        EffectSyntax.ScriptStatBuff(target, value, scriptStatValue(), temporary)
                    }
                    take(ATTACK) -> EffectSyntax.ScriptStatBuff(target, value, null, temporary)
                    take(HEALTH) -> EffectSyntax.ScriptStatBuff(target, null, value, temporary)
                    else -> fail("酒馆属性参数需要攻击力或生命值")
                }
            } else {
                val negative = take(MINUS)
                take(PLUS)
                val amount = number() * if (negative) -1 else 1
                if (current.kind == MEASURE) {
                    if (current.text !in setOf("点", "个")) fail("属性数值单位不匹配")
                    position++
                }
                when {
                    take(SLASH) -> effects += statPair(target, amount, temporary, target.type == TargetTypeEnum.WEAPON)
                    take(ATTACK) -> effects += EffectSyntax.Buff(target, mapOf("ATK" to amount), temporary)
                    take(HEALTH) -> effects += EffectSyntax.Buff(target, mapOf("HEALTH" to amount), temporary)
                    take(DURABILITY) -> {
                        val sourceWeapon = type == "WEAPON" && target == self && abilityEvent == "SECRET_REVEALED"
                        if (target.type != TargetTypeEnum.WEAPON && !sourceWeapon || temporary || amount <= 0) {
                            fail("耐久增益需要已装备武器与永久正数数值")
                        }
                        effects += EffectSyntax.Buff(target, mapOf("DURABILITY" to amount), false)
                    }
                    take(ARMOR) -> {
                        if (armorTarget.type != TargetTypeEnum.HERO || armorTarget.mode != TargetModeEnum.ALL || temporary || amount < 0) fail("护甲效果需要英雄和非负永久数值")
                        effects += EffectSyntax.Armor(AmountSyntax.Constant(amount), armorTarget)
                    }
                    current.kind in setOf(MANA, EMPTY, TEMPORARY_MANA) -> {
                        val empty = take(EMPTY)
                        val temporaryMana = take(TEMPORARY_MANA)
                        if (empty || temporaryMana) take(OF)
                        expect(MANA)
                        if (amount < 0 || target != self && (target.type != TargetTypeEnum.HERO || target.mode != TargetModeEnum.ALL)) {
                            fail("法力水晶需要玩家接收者和非负数值")
                        }
                        val side = if (target == self) TextSideEnum.FRIENDLY else target.side
                        if (temporary || temporaryMana) {
                            if (empty) fail("空水晶不能声明临时可用")
                            effects += EffectSyntax.TemporaryMana(amount, side)
                        } else effects += EffectSyntax.GainMana(amount, empty, side)
                    }
                    else -> fail("期望攻击力、生命值、护甲值或法力水晶")
                }
            }
            if (current.kind == COMMA && tokens.getOrNull(position + 1)?.kind in setOf(KEYWORD, SPELL_POWER)) {
                position++
                continue
            }
            if (current.kind != JOIN || current.text !in setOf("和", "与", "以及")) break
            position++
        } while (true)
        if (target.type == TargetTypeEnum.WEAPON && effects.any { it !is EffectSyntax.Buff || it.stats.keys.any { tag -> tag !in setOf("ATK", "DURABILITY") } }) {
            fail("装备武器仅支持攻击力或耐久增益")
        }
        if (target.mode == TargetModeEnum.RANDOM && effects.size > 1) {
            if (effects.any { it !is EffectSyntax.Buff }) return listOf(EffectSyntax.BindTargets(target, effects))
            val stats = linkedMapOf<String, Int>()
            effects.filterIsInstance<EffectSyntax.Buff>().forEach { buff ->
                buff.stats.forEach { (tag, amount) -> stats[tag] = Math.addExact(stats[tag] ?: 0, amount) }
            }
            return listOf(EffectSyntax.Buff(target, stats, temporary))
        }
        return effects
    }

    private fun joinsFriendlyHand() = current.kind == JOIN && current.text == "和" &&
            tokens.getOrNull(position + 1)?.kind in setOf(YOU, FRIENDLY) && tokens.getOrNull(position + 2)?.kind == HAND

    private fun target(randomPrefix: Boolean = false, selectable: Boolean = true, eventSubject: Boolean = false,
        equippedWeapon: Boolean = false, destroyLocation: Boolean = false, allowQuantifiers: Boolean = true,
        namedTavernExclusion: Boolean = false): TargetSyntax {
        if (!battlegrounds && type == "SPELL" && takePhrase("除了伊瑟拉之外的所有角色")) {
            return TargetSyntax(TargetTypeEnum.CHARACTER, excludedCardName = "伊瑟拉")
        }
        var adjacentCenter: TargetSyntax? = null
        var excludedEventMinion: TargetSyntax? = null
        if (current.kind == REFERENCE) {
            position++
            val reference = previous ?: fail("代词没有可引用的目标")
            if (reference.type == TargetTypeEnum.WEAPON && !equippedWeapon) fail("武器指代仅支持攻击力增益或摧毁")
            requireStableReference(reference)
            if (current.kind == ADJACENT) fail("相邻指代需要保存先前目标的战场邻居")
            if (battlegrounds && current.kind == BESIDES && reference.type == TargetTypeEnum.EVENT_SOURCE) {
                position++
                expect(OF)
                excludedEventMinion = reference
            } else return reference
        }
        if (current.kind == SELF) {
            val token = tokens[position++]
            val reference = if (token.text == "该随从") previousMinion ?: previous ?: self else self
            if (reference.type == TargetTypeEnum.SELF && type != "MINION") fail("本随从指代需要随从来源")
            requireStableReference(reference)
            if (battlegrounds && token.text == "本随从" && current.text in setOf("左", "右") && tokens.getOrNull(position + 1)?.text == "边") {
                if (abilityKind == "deathrattle" || randomPrefix || eventSubject) fail("相对站位需要仍在场的来源和确定的目标")
                val right = current.text == "右"
                position += 2
                take(OF)
                val count = if (current.kind == NUMBER) number().also { measure("个") } else 1
                if (count < 1) fail("相对站位需要正数个位置")
                expect(MINION)
                return remember(TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY, adjacentTo = reference,
                    positionOffsets = if (right) 1..count else -count..-1, excludeDormantAndUntouchable = true))
            }
            return remember(reference)
        }
        var side = TextSideEnum.ANY
        var all = false
        var other = excludedEventMinion != null
        var damaged = false
        var frozen: Boolean? = null
        var random = randomPrefix
        var count: Int? = null
        var countUnit: String? = null
        var edge: TargetModeEnum? = null
        var noRace = false
        var inTavern = false
        val zones = linkedSetOf<String>()
        val keywords = linkedSetOf<String>()
        val statFilters = mutableListOf<StatFilterSyntax>()
        while (true) {
            if (!allowQuantifiers && current.kind in setOf(RANDOM, ALL, NUMBER)) fail("随从数量条件不能重复指定数量或随机范围")
            when (current.kind) {
                FRIENDLY -> { side = TextSideEnum.FRIENDLY; position++ }
                ENEMY -> { side = TextSideEnum.ENEMY; position++ }
                YOU -> { side = TextSideEnum.FRIENDLY; position++ }
                OPPONENT -> { side = TextSideEnum.ENEMY; position++ }
                NO_MINION_RACE -> {
                    if (!battlegrounds || noRace) fail("无类型筛选需要酒馆随从")
                    noRace = true
                    position++
                }
                IN_TAVERN -> {
                    if (!battlegrounds || inTavern) fail("酒馆商品目标需要明确的招募阶段")
                    position++
                    take(OF)
                    inTavern = true
                }
                LEFTMOST, RIGHTMOST -> {
                    if (edge != null) fail("位置选择需要单一方向")
                    edge = if (tokens[position++].kind == LEFTMOST) TargetModeEnum.LEFTMOST else TargetModeEnum.RIGHTMOST
                }
                HAND -> { zones += "HAND"; position++ }
                DECK -> { zones += "DECK"; position++ }
                BOARD -> { zones += "PLAY"; position++ }
                IN -> {
                    if (zones.isEmpty()) fail("区域介词缺少手牌、牌库或战场")
                    position++
                }
                COMMA, JOIN -> {
                    if (zones.isEmpty() || tokens.getOrNull(position + 1)?.kind !in setOf(HAND, DECK, BOARD)) break
                    position++
                }
                ALL -> { all = true; position++ }
                EVERY -> {
                    if (current.text != "每个" || tokens.getOrNull(position + 1)?.kind != HERO) break
                    if (random || count != null) fail("每个英雄不能附带随机或数量修饰")
                    all = true
                    position++
                }
                OTHER -> {
                    if (current.text == "另一个") {
                        if (type != "MINION" && selection == null && explicitSelection == null) {
                            fail("另一个随从需要明确的原随从来源或先前目标")
                        }
                        if (count != null) fail("目标数量重复")
                        count = 1
                        countUnit = "个"
                    }
                    other = true
                    position++
                }
                ADJACENT -> {
                    if (adjacentCenter == null) {
                        if (type != "MINION") fail("相邻目标需要明确的随从来源")
                        if (abilityKind == "deathrattle") fail("亡语相邻目标需要离场前的位置快照")
                        adjacentCenter = self
                    }
                    if (adjacentCenter.type !in setOf(TargetTypeEnum.MINION, TargetTypeEnum.SELF) ||
                        adjacentCenter.mode == TargetModeEnum.ALL && adjacentCenter.type != TargetTypeEnum.SELF) {
                        fail("相邻目标需要确定的单个随从")
                    }
                    position++
                }
                DAMAGED -> { damaged = true; position++ }
                FROZEN_QUALIFIER -> {
                    val verb = tokens.getOrNull(position + 1)?.kind
                    if (current.text == "被" && verb in setOf(PLAY, SUMMON)) {
                        val event = if (verb == PLAY) "CARD_RESOLVED" else "SUMMONED"
                        if (!battlegrounds || abilityKind != "triggered" || event != abilityEvent || triggerRace == null || other)
                            fail("排除随从需要对应的酒馆使用或召唤事件")
                        position += 2
                        expect(OF)
                        if (minionRaces[expect(RACE).text] != triggerRace) fail("排除随从的种族与触发事件不符")
                        expect(BESIDES)
                        expect(OF)
                        other = true
                        excludedEventMinion = TargetSyntax(TargetTypeEnum.EVENT_TARGET)
                        continue
                    }
                    if (frozen != null) fail("冻结状态重复")
                    frozen = tokens[position++].text !in setOf("未被", "没有被")
                    expect(FREEZE)
                    expect(OF)
                }
                UNDAMAGED -> {
                    statFilters += StatFilterSyntax("DAMAGE", StatComparisonEnum.EQUAL, 0)
                    position++
                }
                GOLDEN -> {
                    if (!battlegrounds || eventSubject || tokens.getOrNull(position + 1)?.kind != MINION)
                        fail("金色筛选需要酒馆随从效果目标")
                    position++
                    statFilters += StatFilterSyntax("PREMIUM", StatComparisonEnum.EQUAL, 1)
                }
                EVEN_TAVERN_TIER -> {
                    if (!battlegrounds || eventSubject) fail("等级筛选需要酒馆随从效果目标")
                    position++
                    expect(OF)
                    if (current.kind != MINION) fail("酒馆等级筛选需要随从")
                    statFilters += StatFilterSyntax("TECH_LEVEL", StatComparisonEnum.GREATER, 0)
                    statFilters += StatFilterSyntax("TECH_LEVEL", StatComparisonEnum.EVEN, 0)
                }
                TAVERN_TIER -> {
                    if (!battlegrounds || eventSubject) fail("等级筛选需要酒馆随从效果目标")
                    position++
                    val tier = number()
                    if (tier < 1 || expect(AT_MOST).text != "或更低") fail("酒馆随从筛选需要明确的等级上限")
                    expect(OF)
                    if (current.kind != MINION) fail("酒馆等级筛选需要随从")
                    statFilters += StatFilterSyntax("TECH_LEVEL", StatComparisonEnum.GREATER, 0)
                    statFilters += StatFilterSyntax("TECH_LEVEL", StatComparisonEnum.AT_MOST, tier)
                }

                ATTACK, HEALTH, MAX_HEALTH, COST -> {
                    statFilters += statFilter()
                }
                RANDOM -> { random = true; position++ }
                OF -> position++
                HAVE -> {
                    position++
                    if (current.kind !in setOf(KEYWORD, BATTLECRY, DEATHRATTLE, OVERLOAD, SPELL_POWER)) fail("期望目标关键字")
                }
                KEYWORD, BATTLECRY, DEATHRATTLE, OVERLOAD, SPELL_POWER -> {
                    if (current.text !in cardKeywordTags) fail("目标关键字缺少对应筛选机制")
                    keywords += current.text
                    position++
                }
                NUMBER -> {
                    if (count != null) fail("目标数量重复")
                    count = number()
                    if (current.kind != MEASURE || current.text !in setOf("个", "名", "位", "张", "只", "条")) fail("期望目标数量单位")
                    countUnit = current.text
                    position++
                }
                else -> break
            }
        }
        val excludedRace = if (take(NON)) {
            if (!all || random || eventSubject || zones.any { it != "PLAY" }) fail("排除种族需要明确的全体战场随从")
            val excluded = minionRaces.getValue(expect(RACE).text)
            if (current.kind != MINION || tokens.getOrNull(position + 1)?.kind == CARD) fail("排除种族需要战场随从")
            excluded
        } else null
        val race = if (current.kind == RACE) minionRaces.getValue(tokens[position++].text) else null
        val targetType = when {
            race != null -> { take(MINION); TargetTypeEnum.MINION }
            destroyLocation && all && current.kind == MINION && tokens.getOrNull(position + 1)?.text == "和" &&
                tokens.getOrNull(position + 2)?.kind == LOCATION -> {
                position += 3
                TargetTypeEnum.MINION_OR_LOCATION
            }
            destroyLocation && take(LOCATION) -> TargetTypeEnum.LOCATION
            take(MINION) -> TargetTypeEnum.MINION
            take(CHARACTER) -> TargetTypeEnum.CHARACTER
            take(ENEMIES) -> { side = TextSideEnum.ENEMY; TargetTypeEnum.CHARACTER }
            take(HERO) -> TargetTypeEnum.HERO
            equippedWeapon && take(WEAPON) -> TargetTypeEnum.WEAPON
            else -> fail("期望随从、角色、英雄或已装备武器目标")
        }
        take(CARD)
        if (noRace && (targetType != TargetTypeEnum.MINION || race != null || excludedRace != null))
            fail("无类型筛选只能用于随从")
        if (countUnit == "张" && zones.isEmpty()) fail("按张选择的目标需要明确卡牌区域")
        if (zones.isEmpty()) zones += "PLAY"
        if (inTavern && (targetType != TargetTypeEnum.MINION || zones != setOf("PLAY") || side != TextSideEnum.ANY))
            fail("酒馆商品目标必须是酒保控制的随从")
        val excludedCardName = if (namedTavernExclusion && inTavern && current.kind == OPEN_PAREN) {
            val start = ++position
            while (current.kind !in setOf(EXCEPT, CLOSE_PAREN, OPEN_PAREN, COMMA, PERIOD, EOF)) position++
            if (position == start) fail("排除目标需要随从名称")
            val name = tokens.subList(start, position).joinToString("") { it.text }
            expect(EXCEPT)
            expect(BESIDES)
            expect(CLOSE_PAREN)
            name
        } else null
        if (frozen != null && (zones != setOf("PLAY") || targetType == TargetTypeEnum.WEAPON)) fail("冻结状态需要场上角色")
        if (targetType == TargetTypeEnum.WEAPON && (side == TextSideEnum.ANY || zones != setOf("PLAY") ||
            count != null || all || other || damaged || random || adjacentCenter != null ||
            keywords.isNotEmpty() || statFilters.isNotEmpty())) fail("装备武器目标需要明确所属方且不能附带其他筛选")
        if (adjacentCenter != null && (targetType != TargetTypeEnum.MINION || zones != setOf("PLAY") || eventSubject)) {
            fail("相邻筛选需要战场随从效果目标")
        }
        if (adjacentCenter != null && side != TextSideEnum.ANY &&
            !(side == TextSideEnum.FRIENDLY && adjacentCenter == self)) fail("相邻目标的所属方筛选尚未支持")
        if (zones != setOf("PLAY") && targetType != TargetTypeEnum.MINION) fail("手牌和牌库目前需要随从牌目标")
        if (zones != setOf("PLAY") && side == TextSideEnum.ANY) fail("手牌和牌库目标需要明确所属方")
        val turnEndHealing = abilityEvent == "TURN_ENDED" && current.kind == HEAL && count == 1 && damaged
        val recruitTriggerBuff = battlegrounds && abilityKind == "triggered" &&
                (abilityEvent in setOf(
                    "CARD_PLAYED",
                    "CARD_RESOLVED",
                    "TAVERN_SPELL_CAST_STARTED",
                    "TAVERN_SPELL_CAST",
                    "BLOOD_GEM_PLAYED"
                ) || abilityEvent == "TURN_ENDED" && count != null || excludedEventMinion != null) &&
                (current.kind == GAIN || joinsFriendlyHand()) && targetType == TargetTypeEnum.MINION && zones == setOf("PLAY")
        if (edge != null && (!selectable || eventSubject || side == TextSideEnum.ANY || targetType != TargetTypeEnum.MINION ||
                    count != null || all || random || zones.size != 1 || "DECK" in zones)) fail("位置目标需要同一方手牌或战场上的单个随从")
        if (edge != null && !battlegrounds && (zones != setOf("PLAY") || !destroyLocation && current.kind != DAMAGE)) {
            fail("构筑位置目标需要对单侧战场随从造成伤害或消灭该随从")
        }
        val mode = when {
            edge != null -> edge
            !selectable -> TargetModeEnum.ALL
            random && count == null && current.kind == TRANSFORM -> TargetModeEnum.ALL
            random || turnEndHealing || recruitTriggerBuff && count != null -> TargetModeEnum.RANDOM
            count != null && !all -> TargetModeEnum.CHOSEN
            targetType == TargetTypeEnum.HERO && side == TextSideEnum.ANY && !all -> TargetModeEnum.CHOSEN
            else -> TargetModeEnum.ALL
        }
        if (eventSubject && all) fail("全体对象的事件条件需要累计或批次语义")
        if (zones.size > 1 && mode != TargetModeEnum.ALL) fail("多个区域的随机或选择目标需要统一候选集合")
        if (zones != setOf("PLAY") && mode == TargetModeEnum.CHOSEN) fail("单张手牌或牌库目标需要明确随机或选择方式")
        val target = TargetSyntax(
            targetType,
            side,
            mode,
            count ?: 1,
            other,
            damaged,
            zones,
            keywords,
            excluded = if (other) excludedEventMinion ?: explicitSelection ?: selection else null,
            adjacentTo = adjacentCenter,
            statFilters = statFilters,
            race = race,
            excludedRace = excludedRace,
            frozen = frozen,
            noRace = noRace,
            inTavern = inTavern,
            excludedCardName = excludedCardName,
            excludeDormantAndUntouchable = frozen != null || turnEndHealing || recruitTriggerBuff || edge != null && "PLAY" in zones ||
                targetType in setOf(TargetTypeEnum.LOCATION, TargetTypeEnum.MINION_OR_LOCATION)
        )
        if (count != null && all || count == 0 || mode == TargetModeEnum.CHOSEN && count != 1 && count != null) {
            fail("目标数量无法映射为单一选择")
        }
        return remember(if (mode == TargetModeEnum.CHOSEN) chosen(target) else target)
    }

    private fun requireStableReference(target: TargetSyntax) {
        if (target.mode == TargetModeEnum.RANDOM) fail("后续效果引用随机目标需要保存首次选择结果")
        if (!battlegrounds && target.mode in setOf(TargetModeEnum.LEFTMOST, TargetModeEnum.RIGHTMOST))
            fail("后续效果引用战场两端的目标需要保存首次选择结果")
    }

    private fun chosen(target: TargetSyntax): TargetSyntax {
        if (abilityKind in setOf("deathrattle", "triggered")) fail("自动触发能力不能要求玩家选择目标")
        if (selection != null) fail("多个独立指向需要明确目标关系")
        return remember(target.copy(mode = TargetModeEnum.CHOSEN).also { selection = it })
    }

    private fun remember(target: TargetSyntax): TargetSyntax {
        previous = target
        if (target.type == TargetTypeEnum.MINION || target.type == TargetTypeEnum.SELF && type == "MINION") previousMinion = target
        return target
    }

    private fun readStatReminder(attack: Int, second: Int, secondStat: TokenKindEnum) {
        if (current.kind != PERIOD || tokens.getOrNull(position + 1)?.kind != OPEN_PAREN) return
        position += 2
        fun readStat(expected: Int, stat: TokenKindEnum) {
            expect(if (expected < 0) MINUS else PLUS)
            if (number() != abs(expected)) fail("属性说明与前面的增益数值不一致")
            expect(stat)
        }
        readStat(attack, ATTACK)
        expect(SLASH)
        readStat(second, secondStat)
        expect(CLOSE_PAREN)
    }

    private fun scriptStatValue(): IntValue {
        if (current.kind == NUMBER) return IntValue.Constant(number())
        val slot = expect(STATS_PLACEHOLDER).text[1].digitToInt()
        return IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_${slot + 1}")
    }

    private fun bloodGemBonus(): EffectSyntax.IncreaseBloodGems {
        val (attack, health) = statIncrease()
        return EffectSyntax.IncreaseBloodGems(attack, health)
    }

    private fun statIncrease(): Pair<IntValue, IntValue> {
        expect(PLUS)
        val amount = scriptStatValue()
        val zero = IntValue.Constant(0)
        return when {
            take(ATTACK) -> amount to zero
            take(HEALTH) -> zero to amount
            take(SLASH) -> {
                expect(PLUS)
                amount to scriptStatValue()
            }
            else -> fail("需要明确的攻击力或生命值加成")
        }
    }

    private fun playBloodGems(recipient: TargetSyntax, temporary: Boolean): EffectSyntax.PlayBloodGems {
        if (temporary || recipient.zones != setOf("PLAY") || recipient.type !in setOf(TargetTypeEnum.SELF, TargetTypeEnum.MINION))
            fail("鲜血宝石需要战场上的随从")
        take(EACH)
        if (expect(PLAY).text != "使用") fail("鲜血宝石需要明确的使用动作")
        val count = scriptStatValue()
        measure("张")
        expect(BLOOD_GEM)
        return EffectSyntax.PlayBloodGems(recipient.copy(excludeDormantAndUntouchable = true), count)
    }

    private fun number(): Int {
        val token = expect(NUMBER)
        return token.number ?: throw CardSyntaxException(token, "数值超出整数范围或中文数值格式不支持")
    }

    private fun returnedCardCostChange(): Int {
        val start = position
        val separated = take(COMMA) || take(PERIOD)
        val joined = current.text in setOf("并", "并且") && take(JOIN)
        if (!separated && !joined) return 0
        val referenced = current.kind == REFERENCE && current.text in setOf("其", "它")
        if (referenced) {
            position++
            take(OF)
        }
        if ((!joined && !referenced) || !take(COST)) {
            position = start
            return 0
        }
        return costChange()
    }

    private fun costChange(): Int {
        val decrease = take(REDUCE)
        if (!decrease) expect(INCREASE)
        val parenthesized = take(OPEN_PAREN)
        val amount = number()
        if (parenthesized) expect(CLOSE_PAREN)
        measure("点")
        if (amount <= 0) fail("费用修正需要正数")
        return if (decrease) -amount else amount
    }

    private fun measure(value: String) {
        if (current.kind != MEASURE || current.text != value) fail("期望单位“$value”")
        position++
    }

    private fun loseWeaponDurability(target: TargetSyntax, temporary: Boolean): EffectSyntax {
        if (temporary) fail("耐久消耗不能附带临时持续时间")
        expect(LOSE)
        val amount = number()
        if (amount <= 0) fail("耐久消耗需要正数")
        measure("点")
        expect(DURABILITY)
        return EffectSyntax.LoseDurability(target, amount)
    }

    private fun takeAttackImmunity(): Boolean {
        val attack = if (current.kind == AT) position + 1 else position
        if (tokens.getOrNull(attack)?.kind != ATTACK_ACTION || tokens.getOrNull(attack + 1)?.text != "时") return false
        val keywordIndex = attack + if (tokens.getOrNull(attack + 2)?.text == "具有") 3 else 2
        val keyword = tokens.getOrNull(keywordIndex)
        if (keyword?.kind != KEYWORD || keyword.text != "免疫" ||
            tokens.getOrNull(keywordIndex + 1)?.kind !in setOf(PERIOD, EOF)
        ) return false
        position = keywordIndex + 1
        return true
    }

    private fun take(kind: TokenKindEnum): Boolean {
        if (current.kind != kind) return false
        position++
        return true
    }

    private fun expect(kind: TokenKindEnum): CardToken {
        if (current.kind != kind) fail("期望词元 $kind")
        return tokens[position++]
    }

    private fun fail(message: String): Nothing = throw CardSyntaxException(current, message)
}
