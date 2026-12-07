plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.intellij.platform")
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    // 领域层不依赖平台，ide 单向依赖 core
    implementation(project(":core"))

    // 终端输出：mwiede/jsch（exec 通道的 stdout 直接是 InputStream，最可靠）
    implementation("com.github.mwiede:jsch:0.2.20")

    // 运维面板的会话复用仍在用 MINA（SshSession/SshClientFactory），两个库暂时并存
    implementation("org.apache.sshd:sshd-core:2.13.2") {
        exclude(group = "org.slf4j")
    }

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
    // 模块名是 ide，但发布产物与 sandbox 目录都沿用插件名
    projectName = "TalkingShell"
    buildSearchableOptions = false

    pluginConfiguration {
        name = "TalkingShell"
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
