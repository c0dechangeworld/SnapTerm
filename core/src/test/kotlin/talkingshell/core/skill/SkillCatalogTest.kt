package talkingshell.core.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkillCatalogTest {

    @Test
    fun `ops panel skill is registered`() {
        assertEquals(1, SkillCatalog.skills.size)
        assertEquals("/ops", SkillCatalog.skills.single().command)
    }

    @Test
    fun `command resolves to skill`() {
        assertEquals("ops-panel", SkillCatalog.resolve("/ops")?.id)
    }

    @Test
    fun `command matching ignores case and trailing arguments`() {
        assertEquals("ops-panel", SkillCatalog.resolve("  /OPS cpu  ")?.id)
    }

    @Test
    fun `plain shell commands are not treated as skills`() {
        assertNull(SkillCatalog.resolve("ls -al"))
        assertNull(SkillCatalog.resolve(""))
    }
}
