package dev.lensflow.app.ui

import org.junit.Assert.*
import org.junit.Test

class PhotoEditTest {
    @Test fun rotationsAndCenteredSquareRespectOrientation(){
        assertEquals(4000 to 3000,PhotoEdit().dimensions(4000,3000))
        assertEquals(3000 to 4000,PhotoEdit(turns=1,mirror=true).dimensions(4000,3000))
        assertEquals(3000 to 3000,PhotoEdit(turns=3,square=true).dimensions(3000,4000))
    }
    @Test fun invalidAdjustmentCannotReachRenderer(){
        assertThrows(IllegalArgumentException::class.java){PhotoEdit(brightness=Float.NaN)}
        assertThrows(IllegalArgumentException::class.java){PhotoEdit(contrast=-1f)}
    }
    @Test fun looksAreUniqueAndZeroStrengthIsIdentity(){
        assertEquals(30,FilmLooks.byId.size)
        assertEquals(30,FilmLooks.all.map{it.matrix(1f).toList()}.distinct().size)
        val identity=FloatArray(20){if(it%6==0)1f else 0f}
        FilmLooks.all.forEach{
            assertArrayEquals(identity,it.matrix(0f),0f)
            assertEquals(1f,it.matrix(.5f)[18],0f)
        }
        assertThrows(IllegalArgumentException::class.java){PhotoEdit(strength=1.01f)}
    }
    @Test fun filterPrefsRestoreAndAppendNewLooks(){
        val order=FilmLooks.ordered(listOf("ink","chrome","ink","deleted"))
        assertEquals(FilmLooks.ids.toSet(),order.toSet())
        assertEquals(30,order.size)
        assertEquals("ink",order.first())
        assertEquals("chrome",FilmLooks.visible(order,setOf("ink")).first().id)
        assertTrue(FilmLooks.visible(order,order.toSet()).isEmpty())
        assertEquals(order,FilmLooks.move(FilmLooks.move(order,29,0),0,29))
    }
}
