package talkingshell.core.repository

import talkingshell.core.model.Connection

/**
 * 连接数据访问的抽象（端口）。
 *
 * ide 层只依赖本接口：MVP 用内存实现，后续换成文件/设置持久化时，
 * 工具窗口与弹窗代码都不需要改动。
 */
interface ConnectionRepository {

    fun connections(): List<Connection>

    fun add(connection: Connection)

    fun remove(connection: Connection)

    fun addListener(listener: () -> Unit)

    fun removeListener(listener: () -> Unit)
}
