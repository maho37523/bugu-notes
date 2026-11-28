package com.dspro.android.data

/** Non-secret routing and scope only. Model changes do not widen the approved destination. */
data class SendConsent(val destination: String, val resources: Set<String>) {
    fun covers(other: SendConsent): Boolean = destination == other.destination && resources.containsAll(other.resources)
}
fun consentDestination(config: ApiConfig): String =
    listOf(config.provider, config.baseUrl.trimEnd('/'),
        if (config.provider == "moonshot-cn") config.connectionId else config.chatGptAccountId).joinToString("|")

/** Uses the same trimmed history and references as the transport. Ordinary conversation is one scope. */
internal fun outgoingConsent(
    config: ApiConfig,
    turns: List<ChatTurn>,
    instructions: String,
    memories: List<String>,
    conversationInstructions: String = "",
): SendConsent = SendConsent(consentDestination(config), buildSet {
    add("history")
    for (turn in turns) {
        if (turn.role == "context") add("reference:${scopeDigest(turn.content)}")
        turn.quotedText?.let { add("quote:${scopeDigest(it)}") }
        turn.reasoningContent?.let { add("assistant-reasoning:${scopeDigest(it)}") }
        turn.imageBase64?.let { add("image:${scopeDigest(it)}") }
    }
    if (instructions.isNotBlank()) add("project:${scopeDigest(instructions)}")
    if (conversationInstructions.isNotBlank()) add("conversation-instructions:${scopeDigest(conversationInstructions)}")
    memories.forEach { add("memory:${scopeDigest(it)}") }
    if (config.provider == "deepseek" && config.webSearchEnabled) add("web-search")
})

internal fun SendConsent.canSendWithoutConfirmation(
    isSubscription: Boolean,
    hasSent: Boolean,
    lastDestination: String?,
    remembered: SendConsent?,
): Boolean {
    if (isSubscription && hasSent && (lastDestination ?: remembered?.destination) != destination) return false
    return remembered?.covers(this) == true || (isSubscription && resources == setOf("history"))
}

private fun scopeDigest(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
