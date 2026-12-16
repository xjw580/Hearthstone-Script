package club.xiaojiawei.hs.app.bean

import com.fasterxml.jackson.annotation.JsonProperty
import javafx.beans.property.ObjectProperty
import javafx.beans.property.SimpleObjectProperty
import java.util.*

/**
 * @author 肖嘉威
 * @date 2025/4/8 15:17
 */
class WorkRuleSet : Cloneable {
    var id: String = ""

    private val name: ObjectProperty<String> = SimpleObjectProperty("")

    private val workRules: ObjectProperty<List<WorkRule>> =
        SimpleObjectProperty(emptyList())

    constructor() {}

    constructor(
        name: String,
        workRules: List<WorkRule> = emptyList<WorkRule>(),
        id: String = UUID.randomUUID().toString(),
    ) {
        this.id = id
        this.name.set(name)
        this.workRules.set(workRules)
    }

    fun reGenerateId() {
        id = UUID.randomUUID().toString()
    }

    fun getName(): String = name.get()

    fun nameProperty(): ObjectProperty<String> = name

    fun setName(name: String) {
        this.name.set(name)
    }

    @JsonProperty("timeRules")
    fun getRules(): List<WorkRule> = workRules.get()

    fun rulesProperty(): ObjectProperty<String> = name

    @JsonProperty("timeRules")
    fun setRules(workRules: List<WorkRule>) {
        this.workRules.set(workRules)
    }

    override fun equals(o: Any?): Boolean {
        if (o == null || javaClass != o.javaClass) return false
        val workRuleSet = o as WorkRuleSet
        return id == workRuleSet.id
    }

    override fun hashCode(): Int = Objects.hashCode(id)

    public override fun clone(): WorkRuleSet {
        val clone = WorkRuleSet()
        clone.id = this.id
        clone.name.set(this.name.get())
        clone.workRules.set(
            this.workRules
                .get()
                .map { it.clone() }
                .toList(),
        )
        return clone
    }
}
