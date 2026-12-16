package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.md.MarkdownView
import javafx.event.ActionEvent
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.control.Label
import javafx.scene.layout.Pane
import java.net.URL
import java.util.ResourceBundle

/**
 * @author 肖嘉威
 * @date 2023/10/14 12:43
 */
class VersionMsgController : Initializable {
    @FXML
    protected lateinit var versionDescription: MarkdownView

    @FXML
    protected lateinit var rootPane: Pane

    @FXML
    protected lateinit var version: Label

    override fun initialize(
        url: URL?,
        resourceBundle: ResourceBundle?,
    ) {
        version.text = BuildInfo.VERSION
        val notes = requireNotNull(javaClass.getResource("/release-notes.md"))
        versionDescription.setMarkdown(notes.readText())
    }

    @FXML
    private fun closeWindow(actionEvent: ActionEvent) {
        rootPane.scene.window.hide()
    }
}
