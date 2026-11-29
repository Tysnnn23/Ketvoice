package com.ketvoice.desktop.ui

import androidx.compose.runtime.ExperimentalComposeRuntimeApi
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.tooling.CompositionObserver
import androidx.compose.runtime.tooling.CompositionObserverHandle
import androidx.compose.runtime.tooling.CompositionRegistrationObserver
import androidx.compose.runtime.tooling.ObservableComposition
import androidx.compose.runtime.tooling.observe

/**
 * Counts the recompose scopes Compose enters, in every composition of the running recomposers (the window's and its
 * subcompositions: BoxWithConstraints, lazy lists, popups). Attach it before `setContent`, so each composition is
 * observed from its registration; [reset] starts a measure.
 */
@OptIn(ExperimentalComposeRuntimeApi::class)
internal class RecomposeCounter : AutoCloseable {
    @Volatile var scopes = 0; private set
    private val handles = mutableListOf<CompositionObserverHandle>()

    private val observer = object : CompositionObserver {
        override fun onBeginComposition(composition: ObservableComposition) {}
        override fun onScopeEnter(scope: RecomposeScope) { scopes++ }
        override fun onReadInScope(scope: RecomposeScope, value: Any) {}
        override fun onScopeExit(scope: RecomposeScope) {}
        override fun onEndComposition(composition: ObservableComposition) {}
        override fun onScopeInvalidated(scope: RecomposeScope, value: Any?) {}
        override fun onScopeDisposed(scope: RecomposeScope) {}
    }

    private val registrations = object : CompositionRegistrationObserver {
        override fun onCompositionRegistered(composition: ObservableComposition) { synchronized(handles) { handles += composition.setObserver(observer) } }
        override fun onCompositionUnregistered(composition: ObservableComposition) {}
    }

    /** Observes the recomposers running now; true when there was one. */
    fun attach(): Boolean {
        val running = Recomposer.runningRecomposers.value.mapNotNull(::recomposerOf)
        running.forEach { synchronized(handles) { handles += it.observe(registrations) } }
        return running.isNotEmpty()
    }

    fun reset() { scopes = 0 }

    override fun close() { synchronized(handles) { handles.forEach { it.dispose() }; handles.clear() } }

    /** The recomposer behind its public info (the info is an inner object of it). */
    private fun recomposerOf(info: Any): Recomposer? = runCatching {
        if (info is Recomposer) return info
        val outer = info.javaClass.declaredFields.first { it.name == "this$0" }.apply { isAccessible = true }
        outer.get(info) as? Recomposer
    }.getOrNull()
}
