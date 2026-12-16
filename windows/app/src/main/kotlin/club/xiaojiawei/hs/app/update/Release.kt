package club.xiaojiawei.hs.app.update

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.SoftRunModeEnum
import club.xiaojiawei.hs.common.util.ReleaseVersion
import com.fasterxml.jackson.annotation.JsonProperty
import kotlin.text.format

/**
 * @author 肖嘉威
 * @date 2023/9/16 20:05
 */
class Release : Comparable<Release> {
    @JsonProperty("tag_name")
    var tagName: String = ""

    @JsonProperty("prerelease")
    var isPreRelease = false

    @JsonProperty("name")
    var name: String? = null

    @JsonProperty("body")
    var body: String? = null

    /**
     * @param other the object to be compared.
     * @return
     */
    override fun compareTo(other: Release): Int {
        if (other.tagName.isBlank()) return Int.MAX_VALUE
        val version1: String = this.tagName
        val version2: String = other.tagName
        return compareVersion(version1, version2)
    }

    fun fileName(): String = "%s%s_%s.zip".format(
        PROGRAM_NAME,
        if (BuildInfo.SOFT_RUN_MODE === SoftRunModeEnum.NATIVE) "-native" else "",
        tagName
    )

    override fun toString(): String =
        "Release{" +
                "tagName='$tagName', " +
                "preRelease=$isPreRelease, " +
                "name='$name', " +
                "body='${body?.let { "\n$it".trimIndent() } ?: "null"}'" +
                "}"

    companion object {
        /**
         * 比较版本号大小，支持v前缀
         */
        fun compareVersion(
            version1: String,
            version2: String,
        ): Int {
            val first = ReleaseVersion.parse(version1)
            val second = ReleaseVersion.parse(version2)
            if (first == null || second == null) {
                log.warn { "版本号有误，version1：$version1，version2：$version2" }
                return Int.MAX_VALUE
            }
            return first.compareTo(second)
        }
    }
}
