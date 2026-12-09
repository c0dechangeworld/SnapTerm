package talkingshell.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NewLinkDraftTest {

    @Test
    fun `blank host is rejected`() {
        assertEquals("主机地址不能为空", NewLinkDraft(host = "  ", port = "22").errorOrNull())
    }

    @Test
    fun `blank port is rejected`() {
        assertEquals("端口不能为空", NewLinkDraft(host = "10.0.0.5", port = "").errorOrNull())
    }

    @Test
    fun `non numeric port is rejected`() {
        assertNotNull(NewLinkDraft(host = "10.0.0.5", port = "abc").errorOrNull())
    }

    @Test
    fun `out of range port is rejected`() {
        assertNotNull(NewLinkDraft(host = "10.0.0.5", port = "70000").errorOrNull())
    }

    @Test
    fun `valid draft passes validation`() {
        assertNull(NewLinkDraft(host = "10.0.0.5", user = "root", port = "2222").errorOrNull())
    }

    @Test
    fun `draft maps to connection`() {
        val connection = NewLinkDraft(
            host = " 10.0.0.5 ",
            user = "root",
            password = "secret",
            port = "2222"
        ).toConnection(id = "id-1")

        assertEquals("id-1", connection.id)
        assertEquals("root@10.0.0.5", connection.name)
        assertEquals("root@10.0.0.5:2222", connection.endpoint)
        assertEquals("secret", connection.password)
        assertEquals(2222, connection.port)
    }

    @Test
    fun `name falls back to host when user is blank`() {
        val connection = NewLinkDraft(host = "10.0.0.5", port = "22").toConnection(id = "id-2")
        assertEquals("10.0.0.5", connection.name)
    }

    @Test
    fun `local draft needs neither host nor port`() {
        assertNull(NewLinkDraft(protocol = ConnectionProtocol.LOCAL).errorOrNull())
    }

    @Test
    fun `local draft maps to local connection with default name`() {
        val connection = NewLinkDraft(protocol = ConnectionProtocol.LOCAL)
            .toConnection(id = "id-local")

        assertEquals(ConnectionProtocol.LOCAL, connection.protocol)
        assertEquals("local", connection.name)
        assertEquals("local", connection.endpoint)
        assertEquals("", connection.password)
    }

    @Test
    fun `local draft keeps custom name`() {
        val connection = NewLinkDraft(protocol = ConnectionProtocol.LOCAL, name = "  my-mac  ")
            .toConnection(id = "id-local")
        assertEquals("my-mac", connection.name)
    }
}
