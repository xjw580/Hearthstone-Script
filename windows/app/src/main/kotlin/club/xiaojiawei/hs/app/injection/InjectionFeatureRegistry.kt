package club.xiaojiawei.hs.app.injection

import kotlin.collections.iterator

/**
 * 注入能力的使用方登记与开关同步
 * @author 肖嘉威
 * @date 2026/11/11 16:31
 */
internal class InjectionFeatureRegistry(
    private val connectedProcess: () -> Long?,
    private val switchFeature: (InjectionFeatureEnum, Boolean) -> Unit,
    initialRequests: Map<String, Set<InjectionFeatureEnum>> = emptyMap(),
) {
    private val requests = linkedMapOf<String, Set<InjectionFeatureEnum>>().apply {
        initialRequests.forEach { (owner, features) ->
            if (features.isNotEmpty()) put(owner, features.flatMap { it.requiredFeatures }.toSet())
        }
    }
    private val sentStates = mutableMapOf<InjectionFeatureEnum, Boolean>()
    private var processId: Long? = null

    /**
     * 更新指定使用方的需求；空集合释放该使用方。
     */
    @Synchronized
    fun update(changes: Map<String, Set<InjectionFeatureEnum>>) {
        val previous = requests.toMap()
        for ((owner, features) in changes) {
            if (features.isEmpty()) requests.remove(owner)
            else requests[owner] = features.flatMap { it.requiredFeatures }.toSet()
        }
        try {
            synchronize()
        } catch (failure: Throwable) {
            requests.clear()
            requests.putAll(previous)
            try {
                synchronize()
            } catch (cleanupFailure: Throwable) {
                if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
    }

    /**
     * 同步当前连接的能力开关；未连接时只保留需求。
     * 已发送的开关不代表原生端已确认生效。
     */
    @Synchronized
    fun synchronize() {
        val currentProcess = connectedProcess()
        if (currentProcess != processId) {
            sentStates.clear()
            processId = currentProcess
        }
        if (currentProcess == null) return

        val required = requests.values.flatten().toSet()
        for (feature in InjectionFeatureEnum.entries.asReversed()) {
            if (feature != InjectionFeatureEnum.CONNECTION && feature !in required && sentStates[feature] != false) {
                switchFeature(feature, false)
                sentStates[feature] = false
            }
        }
        for (feature in InjectionFeatureEnum.entries) {
            if (feature != InjectionFeatureEnum.CONNECTION && feature in required && sentStates[feature] != true) {
                switchFeature(feature, true)
                sentStates[feature] = true
            }
        }
    }

    /**
     * DLL 卸载后清除已发送状态，保留使用方需求。
     */
    @Synchronized
    fun reset() {
        processId = null
        sentStates.clear()
    }

    /**
     * 查询能力的需求来源，不表示原生端运行状态。
     */
    @Synchronized
    fun users(): Map<InjectionFeatureEnum, Set<String>> = buildMap {
        for (feature in InjectionFeatureEnum.entries) {
            val owners = requests.filterValues { feature in it }.keys
            if (owners.isNotEmpty()) put(feature, owners.toSet())
        }
    }
}
