package club.xiaojiawei.hs.app.component.svg

import club.xiaojiawei.controls.ico.AbstractIco

/**
 * @author 肖嘉威
 * @date 2026/11/5 9:25
 */
abstract class SvgIco : AbstractIco {
    constructor() : super()

    constructor(color: String?) : super(color)

    init {
        loadSvg("/fxml/component/svg/${javaClass.simpleName}.svg")
    }
}