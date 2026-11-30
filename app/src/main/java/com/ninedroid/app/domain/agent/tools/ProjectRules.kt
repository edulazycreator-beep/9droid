package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubFiles
import kotlin.coroutines.coroutineContext

/**
 * Seperti CLAUDE.md pada Claude Code: saat agent pertama kali menyentuh sebuah repo dalam satu run,
 * isi AGENTS.md / CLAUDE.md repo itu disisipkan ke hasil tool supaya aturan proyek dipatuhi.
 */
object ProjectRules {
    suspend fun prefix(files: GitHubFiles, token: String, repo: GitHubFiles.Repo): String {
        val run = coroutineContext[RunArtifacts] ?: return ""
        if (!run.firstVisit("rules:$repo")) return ""
        val rules = runCatching { files.projectRules(token, repo) }.getOrNull() ?: return ""
        return "[Aturan proyek $repo $rules\n— patuhi aturan di atas selama bekerja di repo ini.]\n\n"
    }
}
