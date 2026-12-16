package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ActionOptions
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.sdk.ConfirmationOptions

internal typealias ConfirmationRejected = ActionInputRejected

internal fun ConfirmationOptions.resolveDefaults(defaults: ConfirmationOptions): ConfirmationOptions =
    ActionOptions.inheritConfirmation(this, defaults)
