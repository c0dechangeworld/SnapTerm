plugins {
    kotlin("jvm") version "2.2.20" apply false
    // Kotlin 2.x 起 Compose 编译器随 Kotlin 版本发布，必须显式应用
    kotlin("plugin.compose") version "2.2.20" apply false
    id("org.jetbrains.intellij.platform") version "2.20.1" apply false
}

group = "com.example"
version = "1.0-SNAPSHOT"

// 子模块沿用同一坐标，产物命名与发布版本保持一致
subprojects {
    group = rootProject.group
    version = rootProject.version
}
