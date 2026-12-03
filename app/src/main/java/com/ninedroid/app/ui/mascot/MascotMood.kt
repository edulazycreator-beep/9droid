package com.ninedroid.app.ui.mascot

import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.ui.screens.chat.ChatUiState

/** Ekspresi maskot 9droid. [eyes] = nama node mata di droid.glb. */
enum class MascotMood(val eyes: String, val label: String) {
    HAPPY("happy", "Senang"),
    THINKING("dot", "Berpikir"),
    WORKING("focus", "Bekerja"),
    ASKING("ask", "Bertanya"),
    SUCCESS("happy", "Berhasil"),
    SAD("sad", "Sedih"),
    ANGRY("angry", "Marah"),
    SLEEP("sleep", "Tidur"),
    DIZZY("x", "Pusing"),
    SHY("shy", "Malu"),
    WINK("wink", "Kedip"),
    LISTENING("dot", "Mendengarkan");

    companion object {
        private val KEY_TROUBLE = Regex("(?i)cooldown|api key|semua rute gagal|tidak ada key|budget|kuota|quota|401|402|429")

        /** Ekspresi dari keadaan chat & agent saat ini. */
        fun from(state: ChatUiState, offline: Boolean = false, justFinished: Boolean = false): MascotMood {
            val s = state.streaming
            return when {
                state.question != null || state.approval != null -> ASKING
                s.active -> {
                    val running = s.steps.lastOrNull { it.status == StepStatus.RUNNING }
                    when {
                        // Pusing hanya sesaat setelah pengaman putaran aktif (langkah terbaru), bukan sepanjang tugas.
                        s.steps.takeLast(2).any { it.title.contains("Pengaman putaran", true) } -> DIZZY
                        running?.type == StepType.TOOL_CALL -> WORKING
                        else -> THINKING
                    }
                }
                else -> {
                    val last = state.messages.lastOrNull()
                    when {
                        last?.isError == true && KEY_TROUBLE.containsMatchIn(last.content) -> ANGRY
                        last?.isError == true -> SAD
                        justFinished -> SUCCESS
                        offline -> SLEEP
                        else -> HAPPY
                    }
                }
            }
        }
    }
}
