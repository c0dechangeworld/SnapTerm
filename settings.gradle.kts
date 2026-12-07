plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

rootProject.name = "TalkingShell"

// core：纯 Kotlin 领域模型与数据访问抽象，不依赖 IntelliJ Platform
// ide：IntelliJ 插件外壳（plugin.xml、动作、工具窗口、Compose UI）
include("core", "ide")
