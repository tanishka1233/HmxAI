package com.hmx.assistant.files.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFileActionsTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** The copy together with `.tmp` should fit into 255 bytes of the file name, leave the extension intact (put it in drafts and preview according to its recognition type), and do not split the characters. */
    @Test fun copyNameKeepsTheExtensionAndFitsTheFileSystem() {
        val ascii = LibraryFileActions.copyName("r".repeat(230) + ".xlsx")
        assertTrue(ascii, ascii.endsWith(".xlsx"))
        assertTrue(bytes("$ascii.tmp") <= 255)

        // Truncated by bytes: 83 Chinese characters plus .pdf is 253 bytes, and adding .tmp will exceed it
        val cjk = LibraryFileActions.copyName("报".repeat(83) + ".pdf")
        assertTrue(cjk, cjk.endsWith(".pdf"))
        assertTrue(bytes("$cjk.tmp") <= 255)

        // When it reaches 240 bytes, the emoji cannot fit, so the whole thing is thrown away without leaving half of it.
        assertEquals("a".repeat(233) + ".txt", LibraryFileActions.copyName("a".repeat(233) + "\uD83D\uDE00" + ".txt"))

        assertEquals("合同.pdf", LibraryFileActions.copyName("合同.pdf"))
        assertEquals("a_b.txt", LibraryFileActions.copyName("a/b.txt"))
        assertEquals("attachment", LibraryFileActions.copyName(".."))
    }
}
