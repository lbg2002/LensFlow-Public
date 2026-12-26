package dev.lensflow.app.ui
import org.junit.Test
import org.junit.Assert.*
class UpdatePanelTest {
    @Test fun notesArePlainText(){
        assertEquals("改进\n• 连接\n• 详情",releaseCopy("## 改进\n- **连接**\n* [详情](https://example.org)"))
        assertEquals("此版本未提供更新说明。",releaseCopy(" "))
        assertTrue(releaseCopy("A".repeat(24000)).length<=6000)
    }
}
