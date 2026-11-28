package com.dspro.android.data.notes

internal class DistillUnitProgressReporter(
    private val stage: DistillStage,
    private val onProgress: (DistillProgress) -> Unit,
) {
    private val throttle = DistillProgressThrottle()

    fun emit(completed: Int, total: Int, force: Boolean = false) {
        throttle.emit(force) {
            onProgress(DistillProgress(stage = stage, unitCompleted = completed, unitTotal = total))
        }
    }
}