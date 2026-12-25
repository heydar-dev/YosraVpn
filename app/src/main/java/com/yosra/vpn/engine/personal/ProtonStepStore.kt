package com.yosra.vpn.engine.personal

import com.yosra.vpn.engine.pow.PowStep
import com.yosra.vpn.engine.pow.PowStepState
import com.yosra.vpn.engine.pow.PowUiStatus
import com.yosra.vpn.engine.pow.PowPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live Proton connection steps, same shape as the EoW steps so the home
 * steps panel renders them identically (green accepted, red rejected).
 * Canonical English text; the panel translates to the selected language.
 * Credentials never enter a step.
 */
object ProtonStepStore {
    private const val MAX_STEPS = 192
    private val mutable = MutableStateFlow(PowUiStatus.Idle)
    val status: StateFlow<PowUiStatus> = mutable.asStateFlow()

    fun reset() {
        mutable.value = PowUiStatus(phase = PowPhase.STARTING)
    }

    fun note(text: String, failed: Boolean = false) {
        val clean = text.trim().take(180)
        if (clean.isEmpty()) return
        val current = mutable.value
        if (current.steps.lastOrNull()?.text == clean) return
        val steps = current.steps.toMutableList()
        val last = steps.lastOrNull()
        if (last != null && last.state == PowStepState.RUNNING) {
            steps[steps.lastIndex] = last.copy(state = PowStepState.DONE)
        }
        steps += PowStep(clean, if (failed) PowStepState.FAILED else PowStepState.RUNNING)
        mutable.value = current.copy(detail = clean, steps = steps.takeLast(MAX_STEPS))
    }

    /** One tested server: "Scan NL-FREE#2 accepted 120ms" / rejected. */
    fun scan(serverName: String, accepted: Boolean, detail: String = "") {
        val text = "Scan $serverName ${if (accepted) "accepted" else "rejected"}" +
            if (detail.isNotBlank()) " $detail" else ""
        val current = mutable.value
        val steps = current.steps.toMutableList()
        if (steps.lastOrNull()?.text == text) return
        steps += PowStep(
            text,
            if (accepted) PowStepState.DONE else PowStepState.FAILED,
        )
        mutable.value = current.copy(steps = steps.takeLast(MAX_STEPS))
    }

    fun finish(ok: Boolean) {
        val current = mutable.value
        val steps = current.steps.toMutableList()
        val last = steps.lastOrNull()
        if (last != null && last.state == PowStepState.RUNNING) {
            steps[steps.lastIndex] = last.copy(
                state = if (ok) PowStepState.DONE else PowStepState.FAILED,
            )
        }
        mutable.value = current.copy(
            phase = if (ok) PowPhase.CONNECTED else PowPhase.FAILED,
            steps = steps,
        )
    }
}
