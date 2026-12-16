package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum

/**
 * 按名称和描述属性解析卡牌引用
 * @author 肖嘉威
 * @date 2026/11/5 23:24
 */
internal class CardReferenceCatalog(
    cards: List<DatabaseCard>,
    private val queryName: ((String) -> List<DatabaseCard>)? = null,
    private val queryIds: ((Collection<String>) -> List<DatabaseCard>)? = null,
    queryYseraMinionIds: () -> List<String> = { emptyList() },
    private val queryDarkmoonPrizes: (Int) -> List<String> = { emptyList() },
) {
    val yseraMinionIds by lazy(queryYseraMinionIds)
    fun darkmoonPrizes(tier: Int): Set<String> = queryDarkmoonPrizes(tier).toSet()

    private val identities = cards.associateByTo(mutableMapOf()) { it.cardId }
    val byId: Map<String, DatabaseCard> get() = identities
    private val keywords = mutableMapOf<String, Set<String>>()
    private val namedCards = if (queryName == null) cards.groupBy { it.name }.toMutableMap()
    else mutableMapOf<String?, List<DatabaseCard>>()

    private fun named(name: String?): List<DatabaseCard> = namedCards.getOrPut(name) {
        if (name == null || queryName == null) emptyList()
        else queryName(name).also { results -> results.associateByTo(identities) { it.cardId } }
    }

    fun tavernMinionIdsNamed(name: String): List<String> =
        named(name).filter { it.cardSet == "1453" && it.type == "MINION" }.map { it.cardId }.sorted()

    fun tavernPower(name: String, dbfId: Int): DatabaseCard? =
        named(name).singleOrNull { it.type == "HERO_POWER" && it.cardSet == "1453" && it.dbfId == dbfId }

    fun constructedMinionIdNamed(name: String): String? =
        named(name).singleOrNull { it.cardSet != "1453" && it.type == "MINION" }?.cardId

    fun cardById(id: String): DatabaseCard? = cardsById(listOf(id)).singleOrNull()

    fun cardsById(ids: Collection<String>): List<DatabaseCard> {
        if (ids.isEmpty()) return emptyList()
        val missing = ids.filterNot(identities::containsKey)
        if (missing.isNotEmpty()) queryIds?.invoke(missing)?.associateByTo(identities) { it.cardId }
        return ids.mapNotNull(identities::get)
    }

    private fun linkedCandidates(
        source: DatabaseCard?, spec: CardReferenceSpec, matches: (DatabaseCard) -> Boolean,
    ): List<DatabaseCard> {
        val links = source?.relatedCardIds.orEmpty().ifEmpty {
            when {
                source == null -> emptySet()
                hasCorruptedMarker(source) -> corruptOriginal(source)?.relatedCardIds.orEmpty() - source.cardId
                source.type == "SPELL" -> named(source.name).singleOrNull { original ->
                    original.relatedCardIds.isNotEmpty() && original.text.orEmpty().contains("双生法术") &&
                            twinspellCopies(original).singleOrNull()?.cardId == source.cardId
                }?.relatedCardIds.orEmpty()
                else -> emptySet()
            }
        }
        val eligible = cardsById(links).filter(matches)
        val name = spec.name.removeSurrounding("“", "”")
        val exact = if (spec.requiresRelatedCard) emptyList() else eligible.filter { it.name == name }
        if (exact.isNotEmpty() || spec.attack == null || spec.health == null || name.isBlank()) return exact
        val secretToken = when (source?.cardId?.removePrefix("CORE_")) {
            "BT_707" -> "伏击者" to "破碎者伏兵"
            "KAR_004" -> "猎豹" to "绅士豹"
            "REV_827" -> "蜘蛛" to "墓穴爬蛛"
            else -> null
        }
        if (secretToken?.first == name) return eligible.filter { it.name == secretToken.second }
        val race = minionRaces[if (spec.requiresRelatedCard) name.removeSuffix("牌") else name]
        return when {
            race != null -> eligible.filter { race in it.races.orEmpty() || CardRaceEnum.ALL in it.races.orEmpty() }
            spec.requiresRelatedCard -> eligible
            else -> eligible.filter { it.name?.contains(name) == true }
        }
    }

    private fun hasCorruptedMarker(card: DatabaseCard): Boolean {
        val text = card.text ?: return false
        if (!text.contains("已腐蚀")) return false
        return CardTextLexer.tokenize(text).firstOrNull {
            it.kind !in setOf(TokenKindEnum.KEYWORD, TokenKindEnum.TRADEABLE, TokenKindEnum.COMMA, TokenKindEnum.PERIOD)
        }?.kind == TokenKindEnum.CORRUPTED
    }

    private fun corruptOriginal(form: DatabaseCard): DatabaseCard? = named(form.name).singleOrNull { original ->
        original.type == form.type && original.cardSet == form.cardSet &&
                form.cardId in original.relatedCardIds && original.text.orEmpty().contains("腐蚀：")
    }

    private fun matchesAttributes(card: DatabaseCard, spec: CardReferenceSpec): Boolean =
        (spec.attack == null || card.type == "MINION" && spec.attack == card.attack) &&
                (spec.health == null || card.type == "MINION" && spec.health == card.health) &&
                (spec.keywords.isEmpty() || card.type == "MINION" && printedKeywords(card).containsAll(spec.keywords)) &&
                (spec.dormantTurns == null || CardTextParser.hasPrintedDormancy(card, spec.dormantTurns)) &&
                (spec.printedAbility == null ||
                        normalizedText(card.text).orEmpty().dropLastWhile { it.first == TokenKindEnum.PERIOD } ==
                        normalizedText(spec.printedAbility).orEmpty().dropLastWhile { it.first == TokenKindEnum.PERIOD }) &&
                (!spec.allMinionTypes || CardRaceEnum.ALL in card.races.orEmpty()) &&
                (spec.races.isEmpty() || card.races?.let { CardRaceEnum.ALL in it || it.containsAll(spec.races) } == true)

    fun handCandidates(spec: CardReferenceSpec, cardType: String?, sourceCardId: String): List<DatabaseCard> {
        val source = byId[sourceCardId]
        val tavern = source?.cardSet == "1453" || source?.type == "BATTLEGROUND_SPELL"
        fun matches(card: DatabaseCard): Boolean {
            val type = if (tavern && card.type == "BATTLEGROUND_SPELL") "SPELL" else card.type
            return type in setOf("MINION", "SPELL", "WEAPON") &&
                    (cardType == null || type == cardType) && matchesAttributes(card, spec)
        }

        if (tavern && spec.name == "酒馆币") {
            val namedCoins = named(spec.name).filter(::matches)
            if (namedCoins.any { it.cardId == "BG28_810" }) {
                // 牌面可指商店法术或普通铸币；贝类收藏家的关联卡和回放均指向普通铸币。
                val coins = (namedCoins + cardsById(listOf("TB_BaconShop_HP_008a")).filter(::matches)).distinctBy { it.cardId }
                val linked = coins.filter { it.cardId in source?.relatedCardIds.orEmpty() }
                if (linked.isNotEmpty()) return linked
                val base = baseTavernMinion(source)
                val inherited = coins.filter { it.cardId in base?.relatedCardIds.orEmpty() }
                if (inherited.size == 1) return inherited
                return coins
            }
        }
        val linked = linkedCandidates(source, spec, ::matches)
        if (source?.cardId == "TB_BaconUps_156" && source.relatedCardIds.isEmpty() && spec.requiresRelatedCard &&
            spec.name == "元素牌" && spec.attack == 3 && spec.health == 3) {
            // 金色商贩元素的出售记录生成两个普通水滴元素。
            return cardsById(listOf("BGS_115t")).filter { matches(it) && CardRaceEnum.ELEMENTAL in it.races.orEmpty() }
        }
        if (spec.bloodGemKeyword != null) {
            val id = when (spec.bloodGemKeyword) {
                "圣盾" -> "BG20_GEM_DivineShield"
                "复生" -> "BG20_GEM_Reborn"
                "嘲讽" -> "BG20_GEM_Taunt"
                else -> return emptyList()
            }
            return linked.ifEmpty { named(spec.name).filter(::matches) }.filter { it.cardId == id }
        }
        if (linked.isEmpty()) {
            if (spec.requiresRelatedCard || spec.allMinionTypes) return emptyList()
            val candidates = named(spec.name).filter(::matches)
            if (tavern && candidates.size > 1 && candidates.count { it.cardSet == "1453" } == 1 &&
                candidates.any { it.type == "BATTLEGROUND_SPELL" && it.cardSet == "1453" }
            ) return candidates.filter { it.cardSet == "1453" }
            if (tavern && candidates.size > 1 && source != null && source.relatedCardIds.isEmpty()) {
                val base = baseTavernMinion(source)
                if (base != null && normalizedText(base.text) == normalizedText(source.text)) {
                    val inherited = candidates.filter { it.cardId in base.relatedCardIds }
                    if (inherited.size == 1) return inherited
                }
            }
            if (!tavern && spec.name == "幸运币" && candidates.size > 1) {
                val coin = candidates.singleOrNull { it.cardId == "GAME_005" && it.type == "SPELL" && it.cost == 0 }
                if (coin != null && candidates.all { it.type == coin.type && it.cost == coin.cost &&
                        normalizedText(it.text) == normalizedText(coin.text) }) return listOf(coin)
            }
            if (tavern && candidates.size == 2 && candidates.all { it.type == "MINION" && it.cardSet == "1453" }) {
                val ordinary = candidates.singleOrNull { candidate ->
                    val golden = candidates.singleOrNull { it.cardId == candidate.tavernForm?.goldenCardId }
                    candidate.tavernForm?.tag == "BACON_TRIPLE_UPGRADE_MINION_ID" &&
                            golden?.tavernForm?.tag == "BACON_TRIPLED_BASE_MINION_ID" &&
                            golden.tavernForm.dbfId == candidate.dbfId
                }
                if (ordinary != null) return listOf(ordinary)
            }
            if (source?.type == "BATTLEGROUND_TRINKET") return candidates.filter { it.cardSet == "1453" }
            if (source?.cardSet == "1453" && spec.name == "鲜血宝石") {
                return candidates.filter { it.cardId == "BG20_GEM" }
            }
            return candidates
        }
        if (linked.size > 1 || source == null) return linked
        val inheritedFrom = if (source.relatedCardIds.isEmpty() && hasCorruptedMarker(source)) corruptOriginal(source)?.cardId else null
        val conflictingSource = named(source.name).any { variant ->
            variant.cardId != inheritedFrom && normalizedText(variant.text) != normalizedText(source.text) &&
                    linked.single().cardId in variant.relatedCardIds
        }
        return if (conflictingSource) emptyList() else linked
    }

    fun shuffledCandidates(effect: EffectSyntax.ShuffleIntoDeck, sourceId: String): List<DatabaseCard> {
        val exact = handCandidates(effect.card, null, sourceId).filterNot { it.cardSet == "1453" }
        val expected = effect.whenDrawn ?: return exact
        val linked = byId[sourceId]?.relatedCardIds.orEmpty()
        val possible = exact.ifEmpty {
            cardsById(linked).filter {
                it.cardSet != "1453" && it.name != effect.card.name && it.name?.contains(effect.card.name) == true
            }
        }
        return possible.filter { card ->
            if (card.type != "SPELL") return@filter false
            val syntax = try {
                CardTextGrammar(CardTextLexer.tokenize(card.text.orEmpty()), card.type).parse()
            } catch (_: CardSyntaxException) {
                return@filter false
            }
            val ability = syntax.abilities.singleOrNull()
            val actual = ability?.effects?.singleOrNull()
            if (syntax.keywords != mapOf("抽到时施放" to 1) || syntax.overload != null || ability?.kind != "onPlay") return@filter false
            if (actual == expected) return@filter true
            if (actual !is EffectSyntax.Summon || expected !is EffectSyntax.Summon || actual.copy(minion = expected.minion) != expected)
                return@filter false
            val token = candidates(actual.minion, card.cardId).singleOrNull() ?: return@filter false
            candidates(expected.minion, sourceId).singleOrNull()?.cardId == token.cardId
        }
    }

    fun candidates(spec: CardReferenceSpec, sourceCardId: String): List<DatabaseCard> {
        val source = byId[sourceCardId]
        fun matches(card: DatabaseCard) = card.type == "MINION" && matchesAttributes(card, spec)
        if (spec.mount) {
            return cardsById(source?.relatedCardIds.orEmpty()).filter(::matches).filter {
                it.name == spec.name || it.name?.substringAfterLast("的") == spec.name
            }
        }
        val linked = linkedCandidates(source, spec, ::matches)
        if (linked.isNotEmpty() || spec.requiresRelatedCard || spec.allMinionTypes || spec.dormantTurns != null) return linked
        if (source?.type == "HERO_POWER" && source.name == "食尸鬼狂暴" && spec.name == "食尸鬼" &&
            spec.attack == 2 && spec.health == 1 && spec.keywords == setOf("冲锋")
        ) return named("疯狂的食尸鬼").filter(::matches)
        val names = if (source?.type == "HERO_POWER" && spec.name == "食尸鬼" &&
            spec.attack == 1 && spec.health == 1 && spec.keywords == setOf("冲锋")
        ) {
            named("脆弱的食尸鬼")
        } else named(spec.name.removeSurrounding("“", "”"))
        val matches = names.filter(::matches)
        if (source?.cardId == "AV_113t3" && spec.name == "蛇" && spec.attack == 2 && spec.health == 2)
            return matches.filter { it.cardSet == source.cardSet }
        // 基础英雄技能的衍生物使用原始实体，皮肤及教学变体不参与选择。
        if (matches.size > 1 && source?.type == "HERO_POWER" &&
            spec.name in setOf("白银之手新兵", "食尸鬼")
        ) {
            return matches.filter { it.cardSet in setOf("2", "LEGACY", "BASIC") }
                .mapNotNull { card -> card.dbfId?.let { it to card } }
                .minByOrNull { it.first }?.second?.let(::listOf).orEmpty()
        }
        return matches
    }

    private data class PublishedWeaponLink(
        val sourceDbfId: Int, val sourceName: String, val sourceType: String,
        val description: CardReferenceSpec, val weaponId: String, val weaponDbfId: Int, val weaponName: String,
    )

    private companion object {
        val publishedWeaponLinks = mapOf(
            // https://hearthstone.blizzard.com/zh-tw/cards/78410/
            "REV_360t2" to PublishedWeaponLink(
                78410, "鹿灵之种", "MINION", CardReferenceSpec("巨弓", 4, 2, emptySet()),
                "REV_360t4", 78502, "鹿角灵弓",
            ),
        )
    }

    fun weaponCandidates(sourceCardId: String, spec: CardReferenceSpec): List<DatabaseCard> {
        val name = spec.name.removeSurrounding("“", "”")
        val generic = name in setOf("武器", "匕首", "剑", "刀", "斧子")
        val source = byId[sourceCardId]
        val published = publishedWeaponLinks[sourceCardId]
        if (published != null && (source?.dbfId != published.sourceDbfId || source.type != published.sourceType ||
                    source.name?.trim() != published.sourceName || spec != published.description ||
                    source.relatedCardIds.isNotEmpty() && source.relatedCardIds != setOf(published.weaponId))
        ) return emptyList()
        val ids = source?.relatedCardIds.orEmpty().ifEmpty {
            if (published != null) setOf(published.weaponId)
            else if (source?.type == "HERO_POWER" && name == "匕首" && spec.health == 2 && spec.keywords.isEmpty()) {
                when (sourceCardId) {
                    "HERO_03bp" -> setOf("CS2_082")
                    "HERO_03bp2" -> setOf("AT_132_ROGUEt")
                    "CS2_083b_H1" -> setOf("CS2_082_H1")
                    "AT_132_ROGUE_H1" -> setOf("AT_132_ROGUEt_H1")
                    "VAN_HERO_03bp" -> setOf("VAN_CS2_082")
                    else -> emptySet()
                }
            } else emptySet()
        }
        val linked =
            cardsById(ids).filter { it.type == "WEAPON" && (published == null || it.dbfId == published.weaponDbfId) }
        if (generic && (linked.isEmpty() || spec.attack == null || spec.health == null)) return emptyList()
        val candidates = (if (linked.isEmpty() && published == null) named(name) else linked).filter { weapon ->
            weapon.type == "WEAPON" &&
                    (spec.attack == null || weapon.attack == spec.attack) &&
                    (spec.health == null || weapon.health == spec.health) &&
                    (spec.keywords.isEmpty() || printedKeywords(weapon).containsAll(spec.keywords))
        }
        if (generic) return candidates
        val exact = candidates.filter { it.name == (published?.weaponName ?: name) }
        if (published != null || exact.isNotEmpty() || linked.isEmpty() || spec.attack == null || spec.health == null) return exact
        return candidates.filter { it.name?.contains(name) == true }
    }

    fun twinspellCopies(source: DatabaseCard): List<DatabaseCard> {
        fun printing(card: DatabaseCard): Pair<Int, List<CardToken>> {
            val tokens = CardTextLexer.tokenize(card.text.orEmpty())
            var start = 0
            var count = 0
            while (tokens[start].text == "双生法术") {
                start++
                count++
                if (tokens[start].kind == TokenKindEnum.PERIOD) start++
            }
            return count to tokens.drop(start)
        }
        fun spellBody(tokens: List<CardToken>) = try {
            CardTextGrammar(tokens, "SPELL").parse()
        } catch (_: CardSyntaxException) {
            null
        }
        val (count, body) = printing(source)
        if (count == 0 || source.name.isNullOrBlank()) return emptyList()
        val parsed by lazy { spellBody(body) }
        val candidates = named(source.name).filter { card ->
            if (card.cardId == source.cardId || card.type != "SPELL" || card.cardSet != source.cardSet ||
                card.cost != source.cost || card.spellSchool != source.spellSchool) return@filter false
            val (remaining, copyBody) = printing(card)
            remaining == count - 1 && (body.map { it.text } == copyBody.map { it.text } ||
                    parsed?.let { it == spellBody(copyBody) } == true)
        }
        if (candidates.size <= 1) return candidates
        val linked = candidates.filter { it.cardId in source.relatedCardIds }
        if (linked.isNotEmpty()) return linked
        val printed = candidates.singleOrNull { it.cardId == source.cardId + "ts" }
        return printed?.let(::listOf) ?: candidates
    }

    fun wildseedLinks(source: DatabaseCard): Set<String> {
        if (source.cardSet != "1637") return source.relatedCardIds
        val original = source.originalCardId?.let(::cardById) ?: return emptySet()
        if (original.cardSet == null || original.cardSet == source.cardSet ||
            source.relatedCardIds.isNotEmpty() && source.relatedCardIds != original.relatedCardIds
        ) return emptySet()
        val printing = source.copy(
            cardId = original.cardId, dbfId = original.dbfId, cardSet = original.cardSet,
            relatedCardIds = original.relatedCardIds, originalCardId = null,
        )
        return if (printing == original) original.relatedCardIds else emptySet()
    }

    fun orderedAnimalCompanions(source: DatabaseCard): List<DatabaseCard> {
        val links = source.relatedCardIds.ifEmpty {
            if (!source.cardId.startsWith("CORE_")) return emptyList()
            val original = cardById(source.cardId.removePrefix("CORE_")) ?: return emptyList()
            if (original.name != source.name || original.type != source.type || normalizedText(original.text) != normalizedText(source.text))
                return emptyList()
            original.relatedCardIds
        }
        if (links.size != 3) return emptyList()
        val companions = cardsById(links).filter { it.type == "MINION" && CardRaceEnum.BEAST in it.races.orEmpty() }
        return listOf("霍弗", "雷欧克", "米莎").map { name -> companions.singleOrNull { it.name == name } ?: return emptyList() }
    }

    fun karazhanPortals(): List<DatabaseCard>? {
        val ids = listOf("KAR_073", "KAR_075", "KAR_076", "KAR_077", "KAR_091")
        return cardsById(ids).takeIf { pool -> pool.size == ids.size && pool.all { it.type == "SPELL" } }
    }

    fun lackeys(): List<DatabaseCard>? {
        val ids = listOf("DAL_613", "DAL_614", "DAL_615", "DAL_739", "DAL_741", "DRG_052", "ULD_616")
        return cardsById(ids).takeIf { pool -> pool.size == ids.size && pool.all { it.type == "MINION" } }
    }

    fun basicTotems(): List<DatabaseCard> =
        listOf("灼热图腾", "石爪图腾", "空气之怒图腾", "治疗图腾").mapNotNull { name ->
            named(name).filter { it.type == "MINION" && it.cardSet in setOf("2", "LEGACY") }
                .mapNotNull { card -> card.dbfId?.let { it to card } }
                .minByOrNull { it.first }?.second
        }

    private fun printedKeywords(card: DatabaseCard): Set<String> = keywords.getOrPut(card.cardId) {
        CardTextLexer.tokenize(card.text.orEmpty()).takeWhile {
            it.kind in setOf(TokenKindEnum.KEYWORD, TokenKindEnum.PERIOD, TokenKindEnum.COMMA)
        }.filter { it.kind == TokenKindEnum.KEYWORD }.map { it.text }.toSet()
    }

    private fun baseTavernMinion(source: DatabaseCard?): DatabaseCard? {
        val form = source?.tavernForm ?: return null
        if (form.tag != "BACON_TRIPLED_BASE_MINION_ID") return null
        return named(source.name).singleOrNull { it.dbfId == form.dbfId && it.tavernForm?.goldenCardId == source.cardId }
    }

    private fun normalizedText(description: String?): List<Pair<TokenKindEnum, String>>? = description?.let { text ->
        CardTextLexer.tokenize(text).filter { it.kind != TokenKindEnum.EOF }.map {
            it.kind to (it.number?.toString() ?: it.text)
        }
    }

}
