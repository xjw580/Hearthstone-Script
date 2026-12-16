package club.xiaojiawei.hs.extractor

/**
 * 本地数据库的结构版本与炉石客户端版本校验结果。
 * @author 肖嘉威
 * @date 2026/11/18 10:01
 */
enum class DatabaseVersionStatusEnum {
    MISSING,
    INCOMPATIBLE_SCHEMA,
    CLIENT_VERSION_MISMATCH,
    MATCH
}
