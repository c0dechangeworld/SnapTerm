package talkingshell.core.repository

import talkingshell.core.model.Connection

/** 内存实现：MVP 阶段的默认数据源。 */
class InMemoryConnectionRepository(
    initial: List<Connection> = emptyList(),
) : ConnectionRepository {

    private val items = initial.toMutableList()
    private val listeners = mutableListOf<() -> Unit>()

    override fun connections(): List<Connection> = items.toList()

    override fun add(connection: Connection) {
        items += connection
        notifyChanged()
    }

    override fun remove(connection: Connection) {
        if (items.remove(connection)) {
            notifyChanged()
        }
    }

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() {
        listeners.toList().forEach { it() }
    }
}
