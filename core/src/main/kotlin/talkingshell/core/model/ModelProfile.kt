package talkingshell.core.model

/**
 * 一份可保存的模型配置。
 *
 * 这里只放非敏感元数据；API key 由 ide 层按 [id] 单独存进 IDE 凭据库，
 * 因此本对象可以安全地参与序列化、日志与测试。
 */
data class ModelProfile(
    val id: String,
    val name: String,
    val library: String,
    val model: String,
    val baseUrl: String,
)
