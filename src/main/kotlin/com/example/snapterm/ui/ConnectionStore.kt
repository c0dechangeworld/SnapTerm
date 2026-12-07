package com.example.snapterm.ui

import androidx.compose.runtime.mutableStateListOf

/** 连接条目（Demo 数据，后续替换为真实的连接配置来源）。 */
internal data class ConnectionItem(
    val name: String,
    val host: String,
    val protocol: String,
    val online: Boolean,
)

/**
 * 插件内部的连接数据源：工具窗口概览与连接管理弹窗共用同一份快照列表，
 * 任一处的增删都会同步刷新另一处。
 */
internal object ConnectionStore {

    val connections = mutableStateListOf(
        ConnectionItem("prod-web-01", "root@10.0.0.12:22", "SSH", true),
        ConnectionItem("staging-db", "deploy@10.0.0.31:2222", "SSH", false),
    )

    fun add() {
        connections.add(
            ConnectionItem(
                name = "新建连接 ${connections.size + 1}",
                host = "user@host:22",
                protocol = "SSH",
                online = false
            )
        )
    }

    fun remove(item: ConnectionItem) {
        connections.remove(item)
    }
}
