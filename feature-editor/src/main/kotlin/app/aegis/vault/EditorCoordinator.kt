package app.aegis.vault

import java.nio.charset.StandardCharsets

enum class BlockStyle {
    PLAIN,
    HEADING,
    BULLET_LIST,
    QUOTE
}

object MarkdownBlocks {
    fun applyBlock(text: String, start: Int, end: Int, style: BlockStyle): String {
        val safeStart = start.coerceIn(0, text.length)
        val safeEnd = end.coerceIn(safeStart, text.length)
        val selected = text.substring(safeStart, safeEnd)
        val lines = selected.split("\n")

        val transformed = lines.joinToString("\n") { line ->
            val stripped = line
                .removePrefix("# ")
                .removePrefix("- ")
                .removePrefix("> ")
            when (style) {
                BlockStyle.PLAIN -> stripped
                BlockStyle.HEADING -> "# $stripped"
                BlockStyle.BULLET_LIST -> "- $stripped"
                BlockStyle.QUOTE -> "> $stripped"
            }
        }
        return text.substring(0, safeStart) + transformed + text.substring(safeEnd)
    }
}

sealed interface EditorState {
    data class Editing(
        val docName: String,
        val format: Format,
        val text: String,
        val dirty: Boolean,
        val selectionStart: Int = text.length,
        val selectionEnd: Int = text.length
    ) : EditorState

    object Saving : EditorState
    data class SaveFailed(val reason: String, val previous: Editing) : EditorState
}

sealed interface EditorBackDecision {
    object CloseEditor : EditorBackDecision
    object ConfirmDiscard : EditorBackDecision
}

class EditorCoordinator(
    private val session: VaultSession,
    private val docName: String,
    private val format: Format,
    initialText: String
) {
    private var state: EditorState = EditorState.Editing(
        docName = docName,
        format = format,
        text = initialText,
        dirty = false
    )

    fun currentState(): EditorState = state

    fun onTextChanged(newText: String, selStart: Int = newText.length, selEnd: Int = newText.length) {
        val editing = when (val s = state) {
            is EditorState.Editing -> s
            is EditorState.SaveFailed -> s.previous
            EditorState.Saving -> return
        }
        state = editing.copy(
            text = newText,
            dirty = true,
            selectionStart = selStart.coerceIn(0, newText.length),
            selectionEnd = selEnd.coerceIn(0, newText.length)
        )
    }

    fun applyBlockStyle(style: BlockStyle) {
        val editing = (state as? EditorState.Editing) ?: (state as? EditorState.SaveFailed)?.previous ?: return
        val updated = MarkdownBlocks.applyBlock(editing.text, editing.selectionStart, editing.selectionEnd, style)
        state = editing.copy(
            text = updated,
            dirty = updated != editing.text || editing.dirty,
            selectionStart = editing.selectionStart.coerceIn(0, updated.length),
            selectionEnd = updated.length
        )
    }

    fun onBack(): EditorBackDecision {
        val editing = (state as? EditorState.Editing) ?: (state as? EditorState.SaveFailed)?.previous
            ?: return EditorBackDecision.ConfirmDiscard
        return if (editing.dirty) EditorBackDecision.ConfirmDiscard else EditorBackDecision.CloseEditor
    }

    fun save(nowMs: Long): Boolean {
        val editing = (state as? EditorState.Editing) ?: (state as? EditorState.SaveFailed)?.previous ?: return false
        state = EditorState.Saving
        val formatByte = if (format == Format.MD) 2.toByte() else 1.toByte()
        val payload = editing.text.toByteArray(StandardCharsets.UTF_8)

        return when (session.commit(listOf(CommitFile(docName, formatByte, payload, nowMs)))) {
            is CommitResult.Ok -> {
                state = editing.copy(dirty = false)
                true
            }
            CommitResult.OutOfSpace -> {
                state = EditorState.SaveFailed("Not enough space in container", editing)
                false
            }
            CommitResult.Corrupt -> {
                state = EditorState.SaveFailed("Container integrity error", editing)
                false
            }
        }
    }
}
