package club.xiaojiawei.hs.example.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.ConfigView
import club.xiaojiawei.hs.sdk.PluginLog
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.hs.sdk.StrategyPlugin
import club.xiaojiawei.hs.sdk.StrategySession
import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.config.compose.ConfigurablePlugin
import club.xiaojiawei.hs.sdk.config.compose.PluginConfigPage
import club.xiaojiawei.hs.sdk.plugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 演示 DEX 导入及 Compose 设置保存的策略插件。
 * @author 肖嘉威
 * @date 2026/11/26 12:56
 */
class ComposeSamplePlugin : StrategyPlugin, ConfigurablePlugin {
    @Volatile
    private var message = DEFAULT_MESSAGE

    override fun definition() = plugin("compose.sample", "Compose 示例", "1.0") {
        strategy("wait", "等待示例") {
            modes = setOf(RunModeEnum.PRACTICE)
            session { StrategySession { Decision.Wait(message) } }
        }
    }

    override fun initialize(config: ConfigView, log: PluginLog) = onConfigChanged(config)

    override fun onConfigChanged(config: ConfigView) {
        message = config[MESSAGE_KEY]?.takeIf(String::isNotBlank) ?: DEFAULT_MESSAGE
    }

    override fun createSettingsPage(config: PluginConfig) = object : PluginConfigPage {
        @Composable
        override fun Content() {
            val scope = rememberCoroutineScope()
            var text by remember { mutableStateOf(config[MESSAGE_KEY] ?: DEFAULT_MESSAGE) }
            var saving by remember { mutableStateOf(false) }
            var status by remember { mutableStateOf("") }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("等待说明") },
                    enabled = !saving,
                )
                Button(
                    enabled = !saving && text.isNotBlank(),
                    onClick = {
                        saving = true
                        status = ""
                        config.put(MESSAGE_KEY, text.trim())
                        val pending = config.save()
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { pending.toCompletableFuture().get() }
                                status = "已保存"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                status = failure.cause?.message ?: failure.message ?: "保存失败"
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text("保存") }
                if (status.isNotEmpty()) Text(status)
            }
        }
    }

    private companion object {
        const val MESSAGE_KEY = "wait.message"
        const val DEFAULT_MESSAGE = "等待示例"
    }
}
