// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * Default [TerminalViewClient] and [TerminalSessionClient] wiring soft keyboard, pinch zoom,
 * clipboard copy/paste, and CTRL/ALT modifiers to [TerminalView].
 */
class KoreonTerminalClient(
    private val context: Context,
    private val getTerminalView: () -> TerminalView?,
    private val isCtrlActive: () -> Boolean,
    private val isAltActive: () -> Boolean,
    private val clearModifiers: () -> Unit,
    private val onSessionFinishedCallback: (finishedSession: TerminalSession, exitStatus: Int) -> Unit,
    private val onTitleChangedCallback: (String) -> Unit = {},
) : TerminalViewClient, TerminalSessionClient {

    private var textSizePx = 28

    override fun onScale(scale: Float): Float {
        if (scale < 0.9f || scale > 1.1f) {
            val increasing = scale > 1.0f
            textSizePx = (textSizePx + if (increasing) 2 else -2).coerceIn(16, 64)
            getTerminalView()?.setTextSize(textSizePx)
            return 1.0f
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent) {
        val view = getTerminalView() ?: return
        view.requestFocus()
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
    override fun shouldEnforceCharBasedInput(): Boolean = false
    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
    override fun isTerminalViewSelected(): Boolean = true
    override fun copyModeChanged(copyMode: Boolean) {}

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = isCtrlActive()
    override fun readAltKey(): Boolean = isAltActive()
    override fun readShiftKey(): Boolean = false
    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
        if (isCtrlActive() || isAltActive()) {
            clearModifiers()
        }
        return false
    }

    override fun onEmulatorSet() {}
    override fun logError(tag: String, message: String) {}
    override fun logWarn(tag: String, message: String) {}
    override fun logInfo(tag: String, message: String) {}
    override fun logDebug(tag: String, message: String) {}
    override fun logVerbose(tag: String, message: String) {}
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {}
    override fun logStackTrace(tag: String, e: Exception) {}

    override fun onTextChanged(changedSession: TerminalSession) {
        getTerminalView()?.onScreenUpdated()
    }

    override fun onTitleChanged(changedSession: TerminalSession) {
        onTitleChangedCallback(changedSession.title ?: "")
    }

    override fun onSessionFinished(finishedSession: TerminalSession) {
        onSessionFinishedCallback(finishedSession, finishedSession.exitStatus)
    }

    override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
        if (text.isNullOrEmpty()) return
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Koreon Terminal", text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = cm.primaryClip ?: return
        if (clip.itemCount > 0) {
            val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
            getTerminalView()?.mEmulator?.paste(text)
        }
    }

    override fun onBell(session: TerminalSession) {}
    override fun onColorsChanged(session: TerminalSession) {
        getTerminalView()?.onScreenUpdated()
    }
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun getTerminalCursorStyle(): Int = 0
}
