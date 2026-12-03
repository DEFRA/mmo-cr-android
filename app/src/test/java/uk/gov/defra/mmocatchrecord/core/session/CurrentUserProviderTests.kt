package uk.gov.defra.mmocatchrecord.core.session

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrentUserProviderTests {
    @Test
    fun `hashOwnerId is a stable 64 character lowercase SHA-256 hex digest`() {
        val hash = hashOwnerId("user-1")

        assertEquals(hash, hashOwnerId("user-1"))
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(hash, hashOwnerId("user-2"))
        assertTrue(!hash.contains("user-1"))
    }

    @Test
    fun `the default ownerKeyFor hashes the server id the same way`() {
        assertEquals(hashOwnerId("abc"), FakeCurrentUserProvider().ownerKeyFor("abc"))
    }

    @Test
    fun `the stub provider always returns the hashed stub user`() =
        runBlocking {
            val provider = StubCurrentUserProvider()

            assertEquals(hashOwnerId("stub-user"), provider.currentOwnerKey())
            assertEquals(provider.currentOwnerKey(), provider.ownerKeyFor("stub-user"))
        }
}
