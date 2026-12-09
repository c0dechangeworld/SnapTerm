package talkingshell.core.persistence

import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectionCodecTest {

    @Test
    fun `round trip keeps every persisted field`() {
        val connections = listOf(
            Connection("conn-1", "prod-web-01", "root", "10.0.0.12", 22, ConnectionProtocol.SSH, online = true),
            Connection("conn-2", "staging-db", "", "10.0.0.31", 2222, ConnectionProtocol.TELNET),
        )

        val decoded = ConnectionCodec.decode(ConnectionCodec.encode(connections))

        assertEquals(2, decoded.size)
        assertEquals("prod-web-01", decoded[0].name)
        assertEquals("root@10.0.0.12:22", decoded[0].endpoint)
        assertEquals("", decoded[1].user)
        assertEquals(2222, decoded[1].port)
        assertEquals(ConnectionProtocol.TELNET, decoded[1].protocol)
        // online 属于运行时状态，不参与持久化
        assertTrue(decoded.none { it.online })
    }

    @Test
    fun `password is never serialized`() {
        val connection = Connection(
            id = "conn-1",
            name = "prod",
            user = "root",
            host = "10.0.0.12",
            port = 22,
            password = "s3cret"
        )

        val raw = ConnectionCodec.encode(listOf(connection))

        assertTrue(!raw.contains("s3cret"))
        assertEquals("", ConnectionCodec.decode(raw).single().password)
    }

    @Test
    fun `special characters survive escaping`() {
        val connection = Connection(
            id = "conn-\t1",
            name = "a\\b",
            user = "multi\nline",
            host = "10.0.0.12",
            port = 22
        )

        val decoded = ConnectionCodec.decode(ConnectionCodec.encode(listOf(connection))).single()

        assertEquals("conn-\t1", decoded.id)
        assertEquals("a\\b", decoded.name)
        assertEquals("multi\nline", decoded.user)
    }

    @Test
    fun `blank and malformed lines are ignored`() {
        val raw = """
            conn-1	prod	root	10.0.0.12	22	SSH

            broken-line
            conn-2	db	deploy	10.0.0.31	bad-port	UNKNOWN
        """.trimIndent()

        val decoded = ConnectionCodec.decode(raw)

        assertEquals(2, decoded.size)
        assertEquals("prod", decoded[0].name)
        assertEquals(22, decoded[1].port)
        assertEquals(ConnectionProtocol.SSH, decoded[1].protocol)
    }

    @Test
    fun `local protocol survives round trip`() {
        val connection = Connection(
            id = "conn-local",
            name = "local",
            user = "",
            host = "",
            port = 0,
            protocol = ConnectionProtocol.LOCAL,
        )

        val decoded = ConnectionCodec.decode(ConnectionCodec.encode(listOf(connection))).single()

        assertEquals(ConnectionProtocol.LOCAL, decoded.protocol)
        assertEquals("local", decoded.endpoint)
    }

    @Test
    fun `empty input decodes to empty list`() {
        assertTrue(ConnectionCodec.decode("").isEmpty())
        assertTrue(ConnectionCodec.decode(ConnectionCodec.encode(emptyList())).isEmpty())
    }
}
