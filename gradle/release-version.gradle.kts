/**
 * 按发布说明文件名确定当前构建版本
 * @author 肖嘉威
 * @date 2026/12/16 20:54
 */
val releaseNotesDir: File by project.extra
val releaseName = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-(dev|beta)\.(\d+))?\.md""")
val releaseChannels = listOf("dev", "beta", "")
val releaseOrder = compareBy<MatchResult>(
    { it.groupValues[1].toBigInteger() },
    { it.groupValues[2].toBigInteger() },
    { it.groupValues[3].toBigInteger() },
    { releaseChannels.indexOf(it.groupValues[4]) },
    { it.groupValues[5].toBigIntegerOrNull() ?: java.math.BigInteger.ZERO },
)

version = releaseNotesDir.listFiles().orEmpty()
    .filter { it.isFile }
    .mapNotNull { releaseName.matchEntire(it.name) }
    .maxWithOrNull(releaseOrder)?.value?.removeSuffix(".md")
    ?: error("未找到发布说明：$releaseNotesDir")
