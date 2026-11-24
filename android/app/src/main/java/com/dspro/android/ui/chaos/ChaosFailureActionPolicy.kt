package com.dspro.android.ui.chaos

enum class ChaosCardAction(val label: String) {
    FOREGROUND_CAPTURE("页面提取"),
    IMPORT_VIDEO("导入视频"),
    RETRY("重试"),
    WEB_SESSION("网页会话"),
    CONFIGURE_ASR("前往设置"),
    CONFIGURE("设置"),
}

data class ChaosFailureActionPlan(
    val primary: ChaosCardAction,
    val secondary: ChaosCardAction?,
    val overflow: List<ChaosCardAction>,
)

data class ChaosFailureInputs(
    val needsForegroundExtract: Boolean,
    val canImportVideo: Boolean,
    val canOpenWebSession: Boolean,
    val canRetry: Boolean = true,
)

fun chaosFailureActionPlan(inputs: ChaosFailureInputs): ChaosFailureActionPlan {
    val extras = mutableListOf<ChaosCardAction>()
    if (inputs.canOpenWebSession) extras += ChaosCardAction.WEB_SESSION

    return if (inputs.needsForegroundExtract) {
        val secondary = when {
            inputs.canImportVideo -> ChaosCardAction.IMPORT_VIDEO
            inputs.canRetry -> ChaosCardAction.RETRY
            else -> null
        }
        val overflow = buildList {
            if (inputs.canRetry && secondary != ChaosCardAction.RETRY) add(ChaosCardAction.RETRY)
            addAll(extras.filter { it !in setOfNotNull(secondary) })
        }
        ChaosFailureActionPlan(
            primary = ChaosCardAction.FOREGROUND_CAPTURE,
            secondary = secondary,
            overflow = overflow,
        )
    } else {
        val secondary = ChaosCardAction.IMPORT_VIDEO.takeIf { inputs.canImportVideo }
        val overflow = extras.filter { it != secondary }
        ChaosFailureActionPlan(
            primary = ChaosCardAction.RETRY,
            secondary = secondary,
            overflow = overflow,
        )
    }
}

fun ChaosFailureActionPlan.directActionCount(): Int =
    1 + if (secondary != null) 1 else 0