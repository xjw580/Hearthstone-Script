package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.ico.SaveIco
import javafx.scene.control.Button

/**
 * @author 肖嘉威
 * @date 2026/11/9 14:20
 */
class SaveButton : Button() {
    init {
        graphic = SaveIco()
        text = "保存"
    }
}