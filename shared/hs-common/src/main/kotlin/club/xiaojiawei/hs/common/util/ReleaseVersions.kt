package club.xiaojiawei.hs.common.util

import java.math.BigInteger

/**
 * 用于比较应用发布版本。
 * @author 肖嘉威
 * @date 2026/11/27 16:50
 */
class ReleaseVersion private constructor(
    val number: String,
    private val major: BigInteger,
    private val minor: BigInteger,
    private val patch: BigInteger,
    private val channelOrder: Int,
    private val sequence: BigInteger,
) : Comparable<ReleaseVersion> {
    val preview: Boolean get() = channelOrder < 2

    override fun compareTo(other: ReleaseVersion): Int = compareValuesBy(
        this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch,
        ReleaseVersion::channelOrder, ReleaseVersion::sequence,
    )

    companion object {
        private val pattern = Regex("""([0-9]+)\.([0-9]+)\.([0-9]+)(?:-(beta|dev)\.([0-9]+))?""")

        fun parse(value: String): ReleaseVersion? {
            val number = value.removePrefix("v")
            val match = pattern.matchEntire(number) ?: return null
            val (major, minor, patch, channel, sequence) = match.destructured
            val order = when (channel) {
                "dev" -> 0
                "beta" -> 1
                else -> 2
            }
            return ReleaseVersion(
                number, major.toBigInteger(), minor.toBigInteger(), patch.toBigInteger(),
                order, sequence.toBigIntegerOrNull() ?: BigInteger.ZERO,
            )
        }
    }
}
