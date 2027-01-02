package com.memoryhub.capture.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGptResponseExtractorTest {
    @Test
    fun recognizesEnglishReadAloudAnchor() {
        assertTrue(ChatGptResponseExtractor.isReadAloudLabel("Read aloud"))
    }

    @Test
    fun recognizesRussianReadAloudAnchor() {
        assertTrue(ChatGptResponseExtractor.isReadAloudLabel("Прочитать вслух"))
    }

    @Test
    fun ignoresOtherActionLabels() {
        assertFalse(ChatGptResponseExtractor.isReadAloudLabel("Copy"))
        assertFalse(ChatGptResponseExtractor.isReadAloudLabel("Share"))
        assertFalse(ChatGptResponseExtractor.isReadAloudLabel("Stop generating"))
    }
}
