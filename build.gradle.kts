plugins {
    kotlin("jvm") version "2.2.20"
    // Kotlin 2.x 起 Compose 编译器随 Kotlin 版本发布，必须显式应用
    kotlin("plugin.compose") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "com.example"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // 目标 IDE：IntelliJ IDEA Community
        intellijIdeaCommunity("2025.2")
        // 复用内置 Terminal（pty4j + JediTerm），避免自己实现 PTY
        bundledPlugin("org.jetbrains.plugins.terminal")
        // Compose 运行时/Jewel 由 IDE 自带模块提供（2025.2 = 252），无需额外打包
        composeUI()
    }
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

intellijPlatform {
    buildSearchableOptions = false

    pluginConfiguration {
        name = "SnapTerm"
        version = "1.0-SNAPSHOT"
        ideaVersion {
            sinceBuild = "252"
            // 不设上限，避免每次 IDE 发版都要改
            untilBuild = provider { null }
        }
    }
}

tasks.test {
    useJUnitPlatform()
}
