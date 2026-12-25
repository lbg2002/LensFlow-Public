package dev.lensflow.app
import org.junit.Assert.*
import org.junit.Test

class DirectoryGrantPolicyTest {
    @Test fun releaseOnlyKnownHistoricalDirectoryAndNeverActiveSourceOrDestination(){
        val old=TreeIdentity("com.android.externalstorage.documents","primary:LensFlow/A")
        val destination=TreeIdentity(old.authority,"primary:LensFlow/B")
        val source=TreeIdentity(old.authority,"1234:DCIM")
        val unknown=TreeIdentity(old.authority,"primary:unrelated")
        val known=setOf(old,destination,source)
        assertTrue(DirectoryGrantPolicy.canRelease(old,known,destination,source,false))
        listOf(destination,source,unknown,old.copy(authority="other")).forEach{
            assertFalse(DirectoryGrantPolicy.canRelease(it,known,destination,source,false))
        }
        assertFalse(DirectoryGrantPolicy.canRelease(old,known,destination,source,true))
        assertFalse(DirectoryGrantPolicy.canRelease(old,known,old,source,false))
    }
}
