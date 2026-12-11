package com.zenith.assistant.agent

import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

object AgentExecutionContext {
    internal val threadAllowedTools = ThreadLocal<Set<String>?>()
    internal val threadSource = ThreadLocal<String?>()

    fun currentAllowedTools(): Set<String>? = threadAllowedTools.get()
    fun currentSource(): String = threadSource.get() ?: "default"
}

class ScopedToolFilterElement(
    val allowedToolNames: Set<String>?,
    val source: String = "default"
) : ThreadContextElement<Pair<Set<String>?, String?>>, AbstractCoroutineContextElement(Key) {

    companion object Key : CoroutineContext.Key<ScopedToolFilterElement>

    override fun updateThreadContext(context: CoroutineContext): Pair<Set<String>?, String?> {
        val prevTools = AgentExecutionContext.threadAllowedTools.get()
        val prevSource = AgentExecutionContext.threadSource.get()
        AgentExecutionContext.threadAllowedTools.set(allowedToolNames)
        AgentExecutionContext.threadSource.set(source)
        return prevTools to prevSource
    }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: Pair<Set<String>?, String?>
    ) {
        val (prevTools, prevSource) = oldState
        if (prevTools == null) AgentExecutionContext.threadAllowedTools.remove()
        else AgentExecutionContext.threadAllowedTools.set(prevTools)

        if (prevSource == null) AgentExecutionContext.threadSource.remove()
        else AgentExecutionContext.threadSource.set(prevSource)
    }
}

suspend fun <T> withScopedTools(
    allowedToolNames: Set<String>?,
    source: String,
    block: suspend () -> T
): T = withContext(ScopedToolFilterElement(allowedToolNames, source)) {
    block()
}
