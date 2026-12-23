package org.touchtool.next

import org.junit.Assert.*
import org.junit.Test

class SelectionTest {
    @Test fun acceptsReverseSelection(){
        assertEquals(5 to 1,decodeSelection((5L shl 32) or 1L,5))
    }
    @Test fun rejectsExpiredAndOutOfBounds(){
        assertNull(decodeSelection(-1,8))
        assertNull(decodeSelection(17,8))
        assertEquals(0 to 0,decodeSelection(0,0))
    }
}
