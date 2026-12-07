package talkingshell.core.repository

import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import kotlin.test.Test
import kotlin.test.assertEquals

class InMemoryConnectionRepositoryTest {

    private fun connection(id: String) = Connection(
        id = id,
        name = id,
        user = "root",
        host = "10.0.0.1",
        port = 22,
        protocol = ConnectionProtocol.SSH
    )

    @Test
    fun `add and remove notify listeners`() {
        val repository = InMemoryConnectionRepository()
        var notifications = 0
        repository.addListener { notifications++ }

        repository.add(connection("a"))
        repository.add(connection("b"))
        repository.remove(connection("a"))

        assertEquals(listOf("b"), repository.connections().map { it.id })
        assertEquals(3, notifications)
    }

    @Test
    fun `endpoint contains user host and port`() {
        assertEquals("root@10.0.0.1:22", connection("a").endpoint)
    }
}
