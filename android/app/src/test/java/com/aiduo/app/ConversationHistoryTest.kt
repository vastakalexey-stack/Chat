package com.aiduo.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationHistoryTest {
    @Test
    fun keepsValidAlternatingHistory() {
        val history = listOf(
            StoredTurn("user", "Привет"),
            StoredTurn("assistant", "Здравствуйте"),
            StoredTurn("user", "Как дела?"),
            StoredTurn("assistant", "Хорошо")
        )

        assertEquals(history, normalizeConversationHistory(history))
    }

    @Test
    fun collapsesConsecutiveUserTurnsAfterFailedGeneration() {
        val history = listOf(
            StoredTurn("user", "Первый запрос"),
            StoredTurn("user", "Повторный запрос"),
            StoredTurn("assistant", "Ответ")
        )

        assertEquals(
            listOf(StoredTurn("user", "Повторный запрос"), StoredTurn("assistant", "Ответ")),
            normalizeConversationHistory(history)
        )
    }

    @Test
    fun dropsUnansweredTrailingUserTurn() {
        val history = listOf(
            StoredTurn("user", "Привет"),
            StoredTurn("assistant", "Здравствуйте"),
            StoredTurn("user", "Запрос, на котором модель упала")
        )

        assertEquals(
            listOf(StoredTurn("user", "Привет"), StoredTurn("assistant", "Здравствуйте")),
            normalizeConversationHistory(history)
        )
    }

    @Test
    fun removesLeadingAssistantAndUnknownRoles() {
        val history = listOf(
            StoredTurn("assistant", "Осиротевший ответ"),
            StoredTurn("system", "Неизвестная роль"),
            StoredTurn("user", "Привет"),
            StoredTurn("assistant", "Здравствуйте")
        )

        assertEquals(
            listOf(StoredTurn("user", "Привет"), StoredTurn("assistant", "Здравствуйте")),
            normalizeConversationHistory(history)
        )
    }
}
