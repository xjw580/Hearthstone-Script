package club.xiaojiawei.hs.app.bean

import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.utils.getValue
import club.xiaojiawei.hs.app.utils.setValue
import club.xiaojiawei.hs.sdk.RunModeEnum
import com.fasterxml.jackson.annotation.JsonIgnore
import javafx.beans.property.*
import java.util.*

/**
 * @author 肖嘉威
 * @date 2025/4/8 15:17
 */
class WorkRule : Cloneable {

    private val id = UUID.randomUUID().toString()

    @JsonIgnore
    val workTimeProperty: ObjectProperty<WorkTime> = SimpleObjectProperty(WorkTime())
    var workTime: WorkTime by workTimeProperty

    @JsonIgnore
    val operatesProperty: ObjectProperty<Set<OperateEnum>> = SimpleObjectProperty(emptySet())
    var operates: Set<OperateEnum> by operatesProperty

    @JsonIgnore
    val runModeProperty: ObjectProperty<RunModeEnum?> = SimpleObjectProperty(null)
    var runMode: RunModeEnum? by runModeProperty

    @JsonIgnore
    val strategyIdProperty: StringProperty = SimpleStringProperty(null)
    var strategyId: String? by strategyIdProperty

    @JsonIgnore
    val deckPosProperty: ObjectProperty<Set<Int>?> = SimpleObjectProperty(null)
    var deckPos: Set<Int>? by deckPosProperty

    @JsonIgnore
    val enableProperty: BooleanProperty = SimpleBooleanProperty(false)
    var enable: Boolean by enableProperty

    @JsonIgnore
    val accountProperty: ObjectProperty<LoginProfile?> = SimpleObjectProperty(null)
    var account: LoginProfile? by accountProperty

    constructor()

    constructor(
        workTime: WorkTime,
        operates: Set<OperateEnum>,
        runMode: RunModeEnum?,
        strategyId: String?,
        deckPos: Set<Int>?,
        enable: Boolean
    ) {
        this.workTime = workTime
        this.operates = operates
        this.runMode = runMode
        this.strategyId = strategyId
        this.deckPos = deckPos
        this.enable = enable
    }

    public override fun clone(): WorkRule {
        val clone = WorkRule()
        clone.workTime = this.workTime.clone()
        clone.operates = this.operates.toSet()
        clone.runMode = this.runMode
        clone.strategyId = this.strategyId
        clone.deckPos = this.deckPos?.toSet()
        clone.enable = this.enable
        clone.account = this.account
        return clone
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as WorkRule

        return id == other.id
    }

    override fun hashCode(): Int {
        return id.hashCode()
    }

}
