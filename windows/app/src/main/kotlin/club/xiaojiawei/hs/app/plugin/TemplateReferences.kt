package club.xiaojiawei.hs.app.plugin

/**
 * 模板和页面控件的代码引用
 * @author 肖嘉威
 * @date 2026/11/11 22:21
 */
sealed interface TemplateRef {
    val id: String
    val storagePath: String
}

data class ResultTemplateRef(override val id: String, override val storagePath: String) : TemplateRef

data class ObjectTemplateRef(override val id: String, override val storagePath: String) : TemplateRef

typealias PageControlRef = club.xiaojiawei.hs.runtime.PageControlRef

enum class TemplateKindEnum { RESULT, OBJECT }

typealias PageCoordinateSpaceEnum = club.xiaojiawei.hs.common.geometry.PageCoordinateSpaceEnum
